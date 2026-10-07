# msgr release (R8) keep rules, on top of proguard-android-optimize.txt and the consumer rules the libraries ship
# (kotlinx-serialization-json and libsignal-client both carry their own META-INF/proguard rules).

# kotlinx.serialization: :core's @Serializable wire models are looked up through their generated companions and
# $serializer classes. Keep them so a minified build cannot strip a serializer the registration flow needs at runtime.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class app.msgr.core.** {
    static ** Companion;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.msgr.core.**$$serializer { *; }

# libsignal: the Rust side calls back into Java by class and member name over JNI, so nothing under its package
# may be renamed or removed (belt-and-braces on top of libsignal.pro).
-keep class org.signal.libsignal.** { *; }
-dontwarn org.signal.libsignal.**

# Tink (pulled in by androidx.security:security-crypto) references errorprone's compile-only annotations. They are
# never on the runtime classpath, so R8 must not treat the missing classes as an error.
-dontwarn com.google.errorprone.annotations.**
