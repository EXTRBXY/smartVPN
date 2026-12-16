# EncryptedSharedPreferences / Tink (optional compile-only annotations)
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn javax.annotation.concurrent.**

# libbox / gomobile JNI
-keep class io.nekohasekai.libbox.** { *; }
-keepclassmembers class * { native <methods>; }

# Kotlin / serialization
-keepattributes *Annotation*, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata { public <methods>; }

-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
}
-keepclasseswithmembers class **$$serializer {
    *** INSTANCE;
}
-keepclassmembers class **$$serializer {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.nothing.mobilecore.shared.**$$serializer { *; }

# Serializable-модели и enum VpnError нужны после R8; остальной shared может сжиматься.
-keep class com.nothing.mobilecore.shared.domain.VpnError { *; }
-keep class com.nothing.mobilecore.shared.domain.VpnException { *; }
-keep class com.nothing.mobilecore.shared.domain.ProfileCheck { *; }
-keep @kotlinx.serialization.Serializable class com.nothing.mobilecore.shared.domain.** { *; }
-keep class * implements com.nothing.mobilecore.shared.domain.WireValue { *; }
