package io.gaelium.wallet.network

import org.bitcoinj.core.BitcoinSerializer
import org.bitcoinj.core.Block
import org.bitcoinj.core.Coin
import org.bitcoinj.core.NetworkParameters
import org.bitcoinj.core.Sha256Hash
import org.bitcoinj.core.StoredBlock
import org.bitcoinj.core.Utils
import org.bitcoinj.store.BlockStore
import org.bitcoinj.utils.MonetaryFormat

/**
 * Network parameters for the Gaelium (GAEL) MainNet.
 *
 * All values extracted from the Gaelium daemon source code
 * (src/chainparams.cpp on N1), and cross-checked against the live mainnet.
 *
 * References:
 *  - Magic bytes 0x47 0x41 0x45 0x4C ("GAEL") : chainparams.cpp L177-180
 *  - P2P port 18100                            : chainparams.cpp L181
 *  - PUBKEY_ADDRESS 38 (G prefix)              : chainparams.cpp L198
 *  - SCRIPT_ADDRESS 122                        : chainparams.cpp L199
 *  - SECRET_KEY 128                            : chainparams.cpp L200
 *  - Genesis 00000019d7cd...aea7dc9e           : chainparams.cpp L186
 *  - SLIP-44 coin type 1313                    : chainparams.cpp L205
 */
class GaeliumMainNetParams : NetworkParameters() {

    init {
        id = ID_MAINNET
        packetMagic = 0x4741454CL
        port = 18100

        addressHeader = 38
        p2shHeader = 122
        dumpedPrivateKeyHeader = 128

        bip32HeaderP2PKHpub = 0x01490B01.toInt()  // Gpub
        bip32HeaderP2PKHpriv = 0x014906C7.toInt()  // Gprv
        bip32HeaderP2WPKHpub = 0x01490B01.toInt()  // same as P2PKH (no native segwit)
        bip32HeaderP2WPKHpriv = 0x014906C7.toInt() // same as P2PKH (no native segwit)

        maxTarget = Utils.decodeCompactBits(0x1e00ffffL)
        interval = INTERVAL
        targetTimespan = TARGET_TIMESPAN

        dnsSeeds = arrayOf()
        addrSeeds = null
        httpSeeds = null

        majorityEnforceBlockUpgrade = 750
        majorityRejectBlockOutdated = 950
        majorityWindow = 1000
        spendableCoinbaseDepth = 100
        subsidyDecreaseBlockCount = 210000
    }

    override fun getPaymentProtocolId(): String = PAYMENT_PROTOCOL_ID_MAINNET

    override fun getGenesisBlock(): Block {
        // Light wallet mode: we don't construct the full genesis block.
        // Use bitcoinj's public API to create a minimal placeholder block.
        return Block.createGenesis(this)
    }

    override fun getProtocolVersionNum(version: ProtocolVersion): Int = version.bitcoinProtocolVersion

    override fun checkDifficultyTransitions(
        storedPrev: StoredBlock,
        nextBlock: Block,
        blockStore: BlockStore
    ) {
        // No-op: Gaelium uses KawPoW + DGW difficulty adjustment.
        // Difficulty verification is delegated to the ElectrumX backend in light wallet mode.
    }

    override fun getMaxMoney(): Coin = MAX_MONEY

    override fun getMinNonDustOutput(): Coin = Coin.valueOf(546)

    override fun getMonetaryFormat(): MonetaryFormat = MonetaryFormat()

    override fun getUriScheme(): String = "gaelium"

    override fun hasMaxMoney(): Boolean = true

    override fun getSerializer(parseRetain: Boolean): BitcoinSerializer =
        BitcoinSerializer(this, parseRetain)

    companion object {
        /** BIP44 derivation path: m/44'/1313'/0'/... */
        const val BIP44_COIN_TYPE = 1313

        const val GAELIUM_GENESIS_HASH_HEX =
            "00000019d7cd63d25139205de6e9f0b671e91df144ba1414bcc8a921aea7dc9e"

        val GAELIUM_GENESIS_HASH: Sha256Hash =
            Sha256Hash.wrap(GAELIUM_GENESIS_HASH_HEX)

        @JvmStatic
        val instance: GaeliumMainNetParams by lazy { GaeliumMainNetParams() }
    }
}
