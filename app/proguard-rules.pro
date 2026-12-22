# kotlinx.serialization: keep generated serializers
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.vaultspec.pass.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.vaultspec.pass.** { kotlinx.serialization.KSerializer serializer(...); }
# BouncyCastle looks up some providers reflectively
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.bouncycastle.**

# VaultSpec account library: JNA and the generated bindings are reached by reflection
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class me.vaultspec.account.** { *; }
-dontwarn java.awt.**
