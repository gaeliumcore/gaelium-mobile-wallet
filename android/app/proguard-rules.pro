# Proguard/R8 rules for Gaelium Wallet Android
# R8 minification rules for Gaelium wallet
# Reference: https://developer.android.com/build/shrink-code

# ── bitcoinj 0.16.3 ─────────────────────────────────────────────
# Bitcoin/Gaelium crypto library. Heavy use of reflection internally
# (network params discovery, URI parsing, protobuf serialization).
# Defensive: keep everything to avoid runtime crashes.
-keep class org.bitcoinj.** { *; }
-keep interface org.bitcoinj.** { *; }
-keepclassmembers class org.bitcoinj.** { *; }
-dontwarn org.bitcoinj.**

# ── Bouncy Castle (transitive via bitcoinj) ──────────────────────
# Crypto provider used by bitcoinj for key operations.
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-keep class org.spongycastle.** { *; }
-dontwarn org.spongycastle.**

# ── Google Protobuf Lite (transitive via bitcoinj) ───────────────
# bitcoinj uses protobuf-javalite for block/transaction serialization.
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.protobuf.**

# ── Google Guava (transitive via bitcoinj) ───────────────────────
-dontwarn com.google.common.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn sun.misc.Unsafe

# ── SLF4J (logging backend for bitcoinj) ─────────────────────────
-dontwarn org.slf4j.**

# ── kotlinx-serialization ────────────────────────────────────────
# Official rules from https://github.com/Kotlin/kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep @Serializable classes and their generated serializers
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static ** INSTANCE;
}

# ── RootBeer (root detection) ──────────────────────────────────
-keep class com.scottyab.rootbeer.** { *; }
-dontwarn com.scottyab.rootbeer.**

# ── Compose ──────────────────────────────────────────────────────
# Compose is generally well-supported by R8 out of the box.
-dontwarn androidx.compose.**
