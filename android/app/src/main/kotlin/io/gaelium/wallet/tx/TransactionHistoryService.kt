package io.gaelium.wallet.tx

import io.gaelium.wallet.electrum.ElectrumSubscriptionClient
import io.gaelium.wallet.electrum.TxHistoryEntry
import io.gaelium.wallet.network.GaeliumMainNetParams
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class TransactionHistoryService(
    private val client: ElectrumSubscriptionClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val params = GaeliumMainNetParams.instance

    /**
     * Fetch a page of transaction summaries for the given scripthash/address.
     * Returns most-recent-first (mempool first, then descending block height).
     *
     * @param totalCount if non-null, receives the total number of txs in history
     */
    suspend fun fetchHistory(
        scripthash: String,
        address: String,
        limit: Int,
        offset: Int,
    ): HistoryPage {
        val entries = fetchRawHistory(scripthash)
        val sorted = entries.sortedWith(
            compareBy<TxHistoryEntry> { if (it.height <= 0) 0 else 1 }
                .thenByDescending { if (it.height <= 0) Long.MAX_VALUE else it.height }
        )
        val window = sorted.drop(offset).take(limit)
        if (window.isEmpty()) return HistoryPage(emptyList(), entries.size)

        val allTxHashes = entries.map { it.tx_hash }.toSet()

        val summaries = coroutineScope {
            window.map { entry ->
                async { buildSummary(entry, address, allTxHashes) }
            }.awaitAll()
        }
        return HistoryPage(summaries, entries.size)
    }

    /**
     * Fetch full details for a single transaction, including fee computed
     * from parent transaction input values.
     */
    suspend fun fetchDetail(txid: String, scripthash: String, address: String): TxDetail {
        val entries = fetchRawHistory(scripthash)
        val allTxHashes = entries.map { it.tx_hash }.toSet()
        val entry = entries.firstOrNull { it.tx_hash == txid }

        val verbose = fetchVerboseTx(txid)
        val vin = verbose["vin"]!!.jsonArray
        val vout = verbose["vout"]!!.jsonArray

        val inputAddresses = vin.mapNotNull { extractInputAddress(it.jsonObject) }
        val outputAddresses = vout.mapNotNull { extractOutputAddress(it.jsonObject) }

        val parsed = parseOutputs(vout, address)
        val inputsFromUs = inputAddresses.any { it == address }

        val direction = classifyDirection(inputsFromUs, parsed.toOthers, vin)
        val netAmountSats = computeNet(direction, parsed.toUs, parsed.toOthers)
        val counterparty = pickCounterparty(direction, parsed.firstOtherAddress, inputAddresses, address)

        // Compute fee by fetching parent txs for input values
        val feeSats = computeFeeFromParents(verbose, entry)

        val confirmations = verbose["confirmations"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val blockHeight = entry?.height?.let { if (it > 0) it.toInt() else null }
        val timestamp = extractTimestamp(verbose)

        return TxDetail(
            txid = txid,
            direction = direction,
            netAmountSats = netAmountSats,
            feeSats = feeSats,
            counterpartyAddress = counterparty,
            confirmations = confirmations,
            blockHeight = blockHeight,
            timestamp = timestamp,
            inputsCount = vin.size,
            outputsCount = vout.size,
            allInputAddresses = inputAddresses,
            allOutputAddresses = outputAddresses,
        )
    }

    // ── internals ──

    private suspend fun fetchRawHistory(scripthash: String): List<TxHistoryEntry> {
        val result = client.request(
            "blockchain.scripthash.get_history",
            buildJsonArray { add(JsonPrimitive(scripthash)) },
        )
        return json.decodeFromJsonElement(
            ListSerializer(TxHistoryEntry.serializer()), result,
        )
    }

    private suspend fun fetchVerboseTx(txHash: String): JsonObject {
        val result = client.request(
            "blockchain.transaction.get",
            buildJsonArray {
                add(JsonPrimitive(txHash))
                add(JsonPrimitive(true))
            },
        )
        return result.jsonObject
    }

    private suspend fun buildSummary(
        entry: TxHistoryEntry,
        ourAddress: String,
        allTxHashes: Set<String>,
    ): TxSummary {
        val verbose = fetchVerboseTx(entry.tx_hash)
        val vin = verbose["vin"]!!.jsonArray
        val vout = verbose["vout"]!!.jsonArray

        val parsed = parseOutputs(vout, ourAddress)
        val inputAddresses = vin.mapNotNull { extractInputAddress(it.jsonObject) }
        val inputsFromUs = inputAddresses.any { it == ourAddress }

        val direction = classifyDirection(inputsFromUs, parsed.toOthers, vin)
        val netAmountSats = computeNet(direction, parsed.toUs, parsed.toOthers)
        val counterparty = pickCounterparty(direction, parsed.firstOtherAddress, inputAddresses, ourAddress)

        val confirmations = verbose["confirmations"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val blockHeight = if (entry.height > 0) entry.height.toInt() else null
        val timestamp = extractTimestamp(verbose)

        return TxSummary(
            txid = entry.tx_hash,
            direction = direction,
            netAmountSats = netAmountSats,
            feeSats = entry.fee ?: -1L,
            counterpartyAddress = counterparty,
            confirmations = confirmations,
            blockHeight = blockHeight,
            timestamp = timestamp,
        )
    }

    private data class ParsedOutputs(
        val toUs: Long,
        val toOthers: Long,
        val firstOtherAddress: String?,
    )

    private fun parseOutputs(vout: kotlinx.serialization.json.JsonArray, ourAddress: String): ParsedOutputs {
        var toUs = 0L
        var toOthers = 0L
        var firstOther: String? = null
        for (output in vout) {
            val obj = output.jsonObject
            // Exact: read from the text of the JSON number, no double.
            val valueSats = Amounts.serverGaelToSats(obj["value"]!!.jsonPrimitive.content)
            val addr = extractOutputAddress(obj)
            if (addr == ourAddress) {
                toUs = Amounts.add(toUs, valueSats)
            } else {
                toOthers = Amounts.add(toOthers, valueSats)
                if (firstOther == null) firstOther = addr
            }
        }
        return ParsedOutputs(toUs, toOthers, firstOther)
    }

    private fun extractOutputAddress(voutObj: JsonObject): String? =
        voutObj["scriptPubKey"]?.jsonObject?.get("addresses")?.jsonArray
            ?.firstOrNull()?.jsonPrimitive?.content

    /**
     * Derive the input address from the scriptSig pubkey (P2PKH).
     * Avoids fetching the parent tx for address resolution.
     */
    private fun extractInputAddress(vinObj: JsonObject): String? {
        if (vinObj.containsKey("coinbase")) return null
        val asm = vinObj["scriptSig"]?.jsonObject?.get("asm")?.jsonPrimitive?.content
            ?: return null
        val parts = asm.split(" ")
        if (parts.size < 2) return null
        val pubkeyHex = parts.last()
        if (pubkeyHex.length !in listOf(66, 130)) return null // compressed or uncompressed
        return try {
            val pubkeyBytes = org.bitcoinj.core.Utils.HEX.decode(pubkeyHex)
            val key = org.bitcoinj.core.ECKey.fromPublicOnly(pubkeyBytes)
            org.bitcoinj.core.Address.fromKey(params, key, org.bitcoinj.script.Script.ScriptType.P2PKH).toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun classifyDirection(
        inputsFromUs: Boolean,
        toOthers: Long,
        vin: kotlinx.serialization.json.JsonArray,
    ): TxDirection {
        val isCoinbase = vin.any { it.jsonObject.containsKey("coinbase") }
        return when {
            isCoinbase -> TxDirection.Received
            inputsFromUs && toOthers > 0 -> TxDirection.Sent
            inputsFromUs -> TxDirection.SelfTransfer
            else -> TxDirection.Received
        }
    }

    private fun computeNet(direction: TxDirection, toUs: Long, toOthers: Long): Long = when (direction) {
        TxDirection.Received -> toUs
        TxDirection.Sent -> -toOthers
        TxDirection.SelfTransfer -> 0L
    }

    private fun pickCounterparty(
        direction: TxDirection,
        firstOtherAddress: String?,
        inputAddresses: List<String>,
        ourAddress: String,
    ): String = when (direction) {
        TxDirection.Sent -> firstOtherAddress ?: "unknown"
        TxDirection.Received -> inputAddresses.firstOrNull { it != ourAddress } ?: inputAddresses.firstOrNull() ?: "unknown"
        TxDirection.SelfTransfer -> ourAddress
    }

    private fun extractTimestamp(verbose: JsonObject): Long =
        verbose["time"]?.jsonPrimitive?.content?.toLongOrNull()
            ?: verbose["blocktime"]?.jsonPrimitive?.content?.toLongOrNull()
            ?: (System.currentTimeMillis() / 1000)

    /**
     * Compute the real fee by summing input values (from parent txs) minus output values.
     * Falls back to TxHistoryEntry.fee for mempool txs, or -1 if unavailable.
     */
    private suspend fun computeFeeFromParents(verbose: JsonObject, entry: TxHistoryEntry?): Long {
        val vin = verbose["vin"]!!.jsonArray
        val vout = verbose["vout"]!!.jsonArray

        if (vin.any { it.jsonObject.containsKey("coinbase") }) return 0L

        val totalOutputSats = Amounts.sumOf(vout) { Amounts.serverGaelToSats(it.jsonObject["value"]!!.jsonPrimitive.content) }

        return try {
            val totalInputSats = coroutineScope {
                vin.map { input ->
                    async {
                        val prevTxid = input.jsonObject["txid"]?.jsonPrimitive?.content ?: return@async 0L
                        val prevIdx = input.jsonObject["vout"]?.jsonPrimitive?.content?.toIntOrNull() ?: return@async 0L
                        val parentTx = fetchVerboseTx(prevTxid)
                        val parentOut = parentTx["vout"]!!.jsonArray[prevIdx].jsonObject
                        Amounts.serverGaelToSats(parentOut["value"]!!.jsonPrimitive.content)
                    }
                }.awaitAll()
            }.let { Amounts.sum(it) }
            if (totalInputSats > 0) Amounts.subtract(totalInputSats, totalOutputSats) else entry?.fee ?: -1L
        } catch (_: Exception) {
            entry?.fee ?: -1L
        }
    }
}

data class HistoryPage(
    val transactions: List<TxSummary>,
    val totalCount: Int,
)
