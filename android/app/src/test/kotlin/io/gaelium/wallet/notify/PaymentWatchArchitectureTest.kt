package io.gaelium.wallet.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File

/**
 * Payment notifications: the background work cannot reach the wallet file or
 * the keys, by construction.
 *
 * 1. Compiled classes: every class of the `notify` package is read, and
 *    every `io/gaelium/wallet/...` class it names is followed, transitively
 *    (constant pools, signatures, Kotlin metadata). None of them may be in
 *    the wallet, storage, keys, backup, state, security, tx or ui packages,
 *    nor be the application object or the activity. The package itself may
 *    not name a private key type of bitcoinj nor the "wallets" folder.
 * 2. The same rules on the source text, comments removed.
 * 3. The worker is built by WorkManager from a Context alone.
 */
class PaymentWatchArchitectureTest {

    private val forbiddenPackages = listOf(
        "io/gaelium/wallet/wallet/",
        "io/gaelium/wallet/storage/",
        "io/gaelium/wallet/keys/",
        "io/gaelium/wallet/backup/",
        "io/gaelium/wallet/state/",
        "io/gaelium/wallet/security/",
        "io/gaelium/wallet/tx/",
        "io/gaelium/wallet/ui/",
    )
    private val forbiddenClasses = setOf(
        "io/gaelium/wallet/GaeliumApplication",
        "io/gaelium/wallet/MainActivity",
    )
    private val forbiddenInPackage = listOf(
        "org/bitcoinj/core/ECKey",
        "org/bitcoinj/core/DumpedPrivateKey",
        "org/bitcoinj/crypto/",
        "org/bitcoinj/wallet/",
    )

    private val classesRoot: File by lazy {
        File(PaymentChecker::class.java.protectionDomain.codeSource.location.toURI())
    }

    /** The compiled classes of the `notify` package, from a directory or a jar. */
    private fun ownClasses(): List<String> {
        val prefix = "io/gaelium/wallet/notify/"
        val names = if (classesRoot.isDirectory) {
            File(classesRoot, prefix).listFiles()!!.map { prefix + it.name }
        } else {
            java.util.zip.ZipFile(classesRoot).use { zip -> zip.entries().toList().map { it.name } }
        }
        return names
            .filter { it.startsWith(prefix) && it.endsWith(".class") && !it.removePrefix(prefix).contains('/') }
            .map { it.removeSuffix(".class") }
    }

    @Test
    fun `the background classes reach nothing of the wallet, the keys or the screens`() {
        val own = ownClasses()
        assertTrue("classes of the package found in $classesRoot: $own", own.size >= 10)
        assertTrue(own.any { it.endsWith("/PaymentWorker") })

        val reached = LinkedHashSet<String>()
        val queue = ArrayDeque(own)
        val missing = mutableListOf<String>()
        while (queue.isNotEmpty()) {
            val name = queue.removeFirst()
            if (!reached.add(name)) continue
            val strings = constantStrings(name)
            if (strings == null) {
                missing += name
                continue
            }
            for (ref in strings.flatMap { CLASS_REF.findAll(it).map { m -> m.value.trimEnd('/', '$') } }) {
                if (ref !in reached) queue += ref
            }
        }

        println("[architecture] ${own.size} classes in notify, ${reached.size} io/gaelium/wallet classes reached, not on the classpath: $missing")
        println("[architecture] reached outside notify: " + reached.filter { !it.startsWith("io/gaelium/wallet/notify/") }.map { it.substringBefore('$') }.toSortedSet())
        val bad = reached.filter { r -> forbiddenPackages.any { r.startsWith(it) } || r.substringBefore('$') in forbiddenClasses }
        assertEquals("forbidden classes reached: $bad", emptyList<String>(), bad)
        // Only generated resource classes may be outside the compiled Kotlin classes.
        assertTrue("unexpected unread classes: $missing", missing.all { it.startsWith("io/gaelium/wallet/R") || it.startsWith("io/gaelium/wallet/BuildConfig") })
        // The closure really goes through the network path.
        assertTrue(reached.contains("io/gaelium/wallet/electrum/ElectrumSubscriptionClient"))
        assertTrue(reached.contains("io/gaelium/wallet/electrum/AppNetwork"))

        for (name in own) {
            val strings = constantStrings(name)!!
            for (s in strings) {
                forbiddenInPackage.forEach { f -> assertTrue("$name names $f", !s.contains(f)) }
                assertTrue("$name names the wallets folder", s != "wallets" && !s.contains("wallets/"))
            }
        }
    }

    @Test
    fun `the background sources import nothing of the wallet either`() {
        val dir = File("src/main/kotlin/io/gaelium/wallet/notify")
        val files = dir.listFiles { f -> f.name.endsWith(".kt") }!!
        assertTrue(files.size >= 6)
        val forbidden = Regex(
            "io\\.gaelium\\.wallet\\.(wallet|storage|keys|backup|state|security|tx|ui)\\b|" +
                "GaeliumApplication|MainActivity|ECKey|DumpedPrivateKey|privateKey|WalletRepository|\"wallets",
        )
        for (f in files) {
            val code = f.readText()
                .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("//[^\n]*"), "")
            val hit = forbidden.find(code)
            assertEquals("${f.name}: ${hit?.value}", null, hit?.value)
        }
    }

    @Test
    fun `the worker is built from a Context alone`() {
        val constructors = PaymentWorker::class.java.constructors
        assertEquals(1, constructors.size)
        assertEquals(
            listOf("android.content.Context", "androidx.work.WorkerParameters"),
            constructors.single().parameterTypes.map { it.name },
        )
        val fieldTypes = PaymentWorker::class.java.declaredFields.map { it.type.name }
        assertTrue("fields: $fieldTypes", fieldTypes.none { it.startsWith("io.gaelium.wallet.") && !it.startsWith("io.gaelium.wallet.notify.") })
    }

    /** The UTF-8 constants of a class file, or null if it is not on the classpath. */
    private fun constantStrings(internalName: String): List<String>? {
        val stream = javaClass.classLoader!!.getResourceAsStream("$internalName.class") ?: return null
        DataInputStream(stream.buffered()).use { input ->
            require(input.readInt() == 0xCAFEBABE.toInt())
            input.readUnsignedShort()
            input.readUnsignedShort()
            val count = input.readUnsignedShort()
            val out = ArrayList<String>()
            var i = 1
            while (i < count) {
                when (val tag = input.readUnsignedByte()) {
                    1 -> out += input.readUTF()
                    3, 4 -> input.skipBytes(4)
                    5, 6 -> { input.skipBytes(8); i++ }
                    7, 8, 16, 19, 20 -> input.skipBytes(2)
                    9, 10, 11, 12, 17, 18 -> input.skipBytes(4)
                    15 -> input.skipBytes(3)
                    else -> error("constant pool tag $tag in $internalName")
                }
                i++
            }
            return out
        }
    }

    private companion object {
        val CLASS_REF = Regex("io/gaelium/wallet/[A-Za-z0-9_/$]+")
    }
}
