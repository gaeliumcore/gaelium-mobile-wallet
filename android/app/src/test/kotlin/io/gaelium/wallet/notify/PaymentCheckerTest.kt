package io.gaelium.wallet.notify

import androidx.core.app.NotificationCompat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Payment notifications, the pass logic, with a scripted
 * server ([WatchTestChain]) and real bitcoinj transactions.
 */
class PaymentCheckerTest {

    @get:Rule val tmp = TemporaryFolder()

    private val chain = WatchTestChain()
    private val notifier = RecordingNotifier()
    private lateinit var store: PaymentWatchStore
    private lateinit var mining: String
    private lateinit var savings: String

    @Before
    fun setup() {
        store = PaymentWatchStore(tmp.root)
        mining = chain.newAddress().second
        savings = chain.newAddress().second
    }

    private fun pass(): PassReport = runBlocking { PaymentChecker(store, chain, notifier).runPass() }

    /** The one transaction of the starting point that was still in the mempool. */
    private var oldMempoolTxid = ""

    private fun enableWithOldHistory() {
        // Existing history: two confirmed payments and one still in the mempool.
        chain.publish(chain.payment(mining, 100_000_000), 90, mining)
        chain.publish(chain.payment(mining, 200_000_000), 95, mining)
        oldMempoolTxid = chain.publish(chain.payment(savings, 300_000_000), 0, savings)
        store.enable(listOf(AccountRef(mining, "Mining"), AccountRef(savings, "Savings")))
    }

    // ==== 1. activation ====

    @Test
    fun `activation takes the existing history as starting point and notifies nothing`() {
        enableWithOldHistory()
        val report = pass()
        assertEquals(0, report.notified)
        assertTrue(notifier.shown.isEmpty())
        assertEquals(0, chain.rawCalls) // not even fetched
        store.accounts().forEach { assertFalse(it.needsStart) }
        assertEquals(95L, store.accounts().first { it.address == mining }.floor)
        // The mempool transaction of the starting point stays old when it confirms.
        chain.confirm(oldMempoolTxid, 96)
        pass()
        assertTrue(notifier.shown.isEmpty())
    }

    // ==== 2. new unconfirmed payment ====

    @Test
    fun `a new unconfirmed payment gives one pending notification, exact to the satoshi, on the right account`() {
        enableWithOldHistory()
        pass()
        val txid = chain.publish(chain.payment(mining, 25_000_000_001), 0, mining)
        pass()
        val shown = notifier.shown.single()
        assertEquals(txid, shown.txid)
        assertEquals(25_000_000_001, shown.amountSats)
        assertEquals("Mining", shown.accountName)
        assertTrue(shown.pending)
        assertFalse(shown.miningReward)
        assertEquals("Received 250.00000001 GAEL on Mining (pending)", PaymentNotificationContent.text(shown))
    }

    @Test
    fun `only the outputs paying the account count, to the satoshi`() {
        enableWithOldHistory()
        pass()
        val other = chain.newAddress().second
        chain.publish(chain.payment(savings, 1, extraTo = other to 999_999_999), 0, savings)
        pass()
        assertEquals(1L, notifier.shown.single().amountSats)
        assertEquals("Received 0.00000001 GAEL on Savings (pending)", PaymentNotificationContent.text(notifier.shown.single()))
    }

    // ==== 3. same payment again, then confirmed ====

    @Test
    fun `the same payment at the next pass, then confirmed, gives no new notification`() {
        enableWithOldHistory()
        pass()
        val txid = chain.publish(chain.payment(mining, 250_00000000), 0, mining)
        pass()
        assertEquals(1, notifier.shown.size)

        val historiesBefore = chain.historyCalls
        pass() // nothing changed: the status alone answers
        assertEquals(historiesBefore, chain.historyCalls)
        assertEquals(1, notifier.shown.size)

        chain.confirm(txid, 100) // status changes, the payment is now confirmed
        pass()
        assertEquals(1, notifier.shown.size)

        // 200 blocks later it is under the floor and forgotten from the list, still old.
        chain.publish(chain.payment(chain.newAddress().second, 5), 300, mining)
        pass()
        assertEquals(1, notifier.shown.size)
        val entry = store.accounts().first { it.address == mining }
        assertTrue(entry.floor >= 100)
        assertFalse(entry.seen.any { it.txid == txid })
        pass()
        assertEquals(1, notifier.shown.size)
    }

    @Test
    fun `a payment first seen already confirmed is notified once, without pending`() {
        enableWithOldHistory()
        pass()
        chain.publish(chain.payment(savings, 7_00000000), 120, savings)
        pass()
        assertFalse(notifier.shown.single().pending)
        assertEquals("Received 7 GAEL on Savings", PaymentNotificationContent.text(notifier.shown.single()))
        pass()
        assertEquals(1, notifier.shown.size)
    }

    // ==== 4 (part). same key used elsewhere ====

    @Test
    fun `a send made with the account key elsewhere, and its change, is not notified`() {
        val (key, address) = chain.newAddress()
        store.enable(listOf(AccountRef(address, "Desktop")))
        pass()
        val tx = chain.payment(chain.newAddress().second, 1_00000000, from = key, extraTo = address to 4_00000000)
        chain.publish(tx, 0, address)
        pass()
        assertTrue(notifier.shown.isEmpty())
    }

    // ==== 5. mining reward ====

    @Test
    fun `a mining reward on an account notifies`() {
        enableWithOldHistory()
        pass()
        chain.publish(chain.coinbase(mining, 250_00000000), 130, mining)
        pass()
        val shown = notifier.shown.single()
        assertTrue(shown.miningReward)
        assertEquals("Received 250 GAEL on Mining (mining reward)", PaymentNotificationContent.text(shown))
    }

    // ==== 6. recomputed txid ====

    @Test
    fun `a transaction whose recomputed txid does not match is ignored, nothing notified nor remembered`() {
        enableWithOldHistory()
        pass()
        val genuine = chain.payment(mining, 3_00000000)
        val txid = chain.publish(genuine, 0, mining)
        val statusBefore = store.accounts().first { it.address == mining }.status
        // The server answers with the bytes of ANOTHER transaction that pays far more.
        chain.raw[txid] = chain.raw.getValue(chain.publish(chain.payment(mining, 900_000_00000000), 0))

        val report = pass()
        assertEquals(1, report.rejected)
        assertTrue(notifier.shown.isEmpty())
        val entry = store.accounts().first { it.address == mining }
        assertFalse(entry.seen.any { it.txid == txid })
        assertEquals(statusBefore, entry.status) // the next pass tries again
        val stateText = File(store.directory, PaymentWatchStore.FILE_NAME).readText()
        assertFalse(stateText.contains(txid))

        // Correct bytes later: notified once, with the real amount.
        chain.raw[txid] = org.bitcoinj.core.Utils.HEX.encode(genuine.bitcoinSerialize())
        pass()
        assertEquals(3_00000000L, notifier.shown.single().amountSats)
    }

    @Test
    fun `unreadable bytes are ignored the same way`() {
        enableWithOldHistory()
        pass()
        val txid = chain.publish(chain.payment(mining, 1_00000000), 0, mining)
        chain.raw[txid] = "zz"
        assertEquals(1, pass().rejected)
        assertTrue(notifier.shown.isEmpty())
        assertFalse(store.accounts().first { it.address == mining }.seen.any { it.txid == txid })
    }

    // ==== races, bounds, cost ====

    @Test
    fun `turning the option off during a pass brings nothing back and shows nothing`() {
        enableWithOldHistory()
        pass()
        chain.publish(chain.payment(mining, 1_00000000), 0, mining)
        chain.onRawTransaction = { store.disable() }
        pass()
        assertTrue(notifier.shown.isEmpty())
        assertFalse(store.directory.exists())
        assertFalse(store.isEnabled())
    }

    @Test
    fun `an address removed during a pass is not brought back`() {
        enableWithOldHistory()
        pass()
        chain.publish(chain.payment(mining, 1_00000000), 0, mining)
        chain.onRawTransaction = { store.syncAccounts(listOf(AccountRef(savings, "Savings"))) }
        pass()
        assertTrue(notifier.shown.isEmpty())
        assertEquals(listOf(savings), store.accounts().map { it.address })
    }

    @Test
    fun `a rename during a pass shows the new name`() {
        enableWithOldHistory()
        pass()
        chain.publish(chain.payment(mining, 1_00000000), 0, mining)
        chain.onRawTransaction = {
            store.syncAccounts(listOf(AccountRef(mining, "Rig"), AccountRef(savings, "Savings")))
        }
        pass()
        assertEquals("Rig", notifier.shown.single().accountName)
    }

    @Test
    fun `with 20 accounts and nothing new a pass asks 20 statuses and nothing else`() {
        val accounts = (1..20).map { AccountRef(chain.newAddress().second, "Account $it") }
        accounts.forEach { chain.publish(chain.payment(it.address, 1_00000000), 50, it.address) }
        store.enable(accounts)
        pass() // starting point: 20 statuses + 20 histories
        assertEquals(20, chain.statusCalls)
        assertEquals(20, chain.historyCalls)
        pass()
        assertEquals(40, chain.statusCalls)
        assertEquals(20, chain.historyCalls)
        assertEquals(0, chain.rawCalls)
    }

    @Test
    fun `the state is bounded`() {
        val (_, address) = chain.newAddress()
        store.enable(listOf(AccountRef(address, "Busy")))
        pass()
        repeat(PaymentChecker.MAX_FETCH_PER_ADDRESS + 10) {
            chain.publish(chain.payment(address, 1_000L + it), 0, address)
        }
        pass()
        assertEquals(PaymentChecker.MAX_FETCH_PER_ADDRESS, notifier.shown.size)
        pass() // the rest waited for this pass
        assertEquals(PaymentChecker.MAX_FETCH_PER_ADDRESS + 10, notifier.shown.size)
        assertEquals(notifier.shown.size, notifier.shown.map { it.txid }.toSet().size)
        assertTrue(store.accounts().single().seen.size <= PaymentWatchStore.MAX_SEEN_PER_ADDRESS)
        repeat(PaymentWatchStore.MAX_SENT + 5) { store.recordSent(String.format("%064x", it)) }
        assertEquals(PaymentWatchStore.MAX_SENT, store.sentTxids().size)
        store.enable((1..30).map { AccountRef(chain.newAddress().second, "A$it") })
        assertEquals(PaymentWatchStore.MAX_ACCOUNTS, store.accounts().size)
    }

    @Test
    fun `a damaged state file turns the option off and keeps nothing`() {
        store.enable(listOf(AccountRef(mining, "Mining")))
        File(store.directory, PaymentWatchStore.FILE_NAME).writeText("{not json")
        assertFalse(store.isEnabled())
        assertFalse(store.directory.exists())
    }

    // ==== 10. notification content ====

    @Test
    fun `the public version has no amount and no account name, the private one has both`() {
        val payment = ReceivedPayment(
            txid = "ab".repeat(32), address = mining, accountName = "Mining",
            amountSats = 250_00000000, pending = true, miningReward = false,
        )
        val spec = PaymentNotificationContent.of(payment)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, spec.visibility)
        assertEquals("Gaelium Wallet", spec.publicTitle)
        assertEquals("Payment received", spec.publicText)
        val public = spec.publicTitle + " " + spec.publicText
        assertFalse(public.contains("250"))
        assertFalse(public.contains("Mining"))
        assertFalse(public.any { it.isDigit() })
        assertEquals("Payment received", spec.title) // the title is all a locked screen may show
        assertFalse(spec.title.any { it.isDigit() })
        assertEquals("Received 250 GAEL on Mining (pending)", spec.text)
    }

    @Test
    fun `amounts are written to the satoshi without trailing zeros`() {
        assertEquals("250", PaymentNotificationContent.exactGael(250_00000000))
        assertEquals("250.5", PaymentNotificationContent.exactGael(250_50000000))
        assertEquals("0.00000001", PaymentNotificationContent.exactGael(1))
        assertEquals("1 000.00000001", PaymentNotificationContent.exactGael(1_000_00000001))
        assertEquals("10", PaymentNotificationContent.exactGael(10_00000000))
    }
}
