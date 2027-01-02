# Add project specific ProGuard rules here.
-keepattributes *Annotation*
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}

# Keep JNI native methods and classes for decent USB audio
-keepclasseswithmembernames class com.decent.usbaudio.** {
    native <methods>;
}
-keep class com.decent.usbaudio.** { *; }

# Keep JNI native methods and bridge class for parametric EQ engine
-keepclasseswithmembernames class Akari.NCM.player.core.eq.NativeEqBridge {
    native <methods>;
}
-keep class Akari.NCM.player.core.eq.NativeEqBridge { *; }

# Keep JNI bridge class for Glasmio native liquid glass field
-keep class io.github.neoruaa.glasmio.glass.LiquidMenuNativeField { *; }
