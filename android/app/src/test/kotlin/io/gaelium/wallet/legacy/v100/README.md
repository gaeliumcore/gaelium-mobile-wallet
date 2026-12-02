# v1.0.0 read path, for backup compatibility tests only

These files are copied VERBATIM from commit f3961aa (Android v1.0.0),
`android/app/src/main/kotlin/io/gaelium/wallet/<same path>`. The only
change: every reference to `io.gaelium.wallet.(backup|state|storage|wallet|keys)`
(package, imports and fully qualified names) becomes
`io.gaelium.wallet.legacy.v100.(...)`, so that they can live next to the
current code. Replacing `io.gaelium.wallet.legacy.v100.`
by `io.gaelium.wallet.` gives back each original file byte for byte (checked
when they were added). They are used by BackupFormatTest only.
