# sherpa-onnx: the JNI code reads the config data classes' fields by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Our own JNI bridge to the Tiny Voca TTS engine.
-keep class com.itantra.app.speech.TinyVocaNative { *; }
-keepclasseswithmembernames class * { native <methods>; }
