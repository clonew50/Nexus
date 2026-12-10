# Nexus ProGuard rules

# Bouncy Castle is used for X25519 / Ed25519 only. Keep algorithm lookups intact.
-keep class org.bouncycastle.jcajce.provider.asymmetric.** { *; }
-keep class org.bouncycastle.crypto.** { *; }

# Room generated implementations are resolved by name.
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Protobuf-lite (if enabled later) keeps generated message classes.
-dontwarn com.google.protobuf.**

# Kotlin metadata is required for reflection-free serialization of data classes.
-keepattributes *Annotation*, InnerClasses, Signature