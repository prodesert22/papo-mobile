# Regras específicas do app. As bibliotecas trazem as próprias regras de consumo, com uma exceção:

# O libwebrtc do webrtc-sdk (io.github.webrtc-sdk:android) não traz regra de consumo, e o código nativo chama classes,
# métodos e campos Java pelo nome (JNI): os de org.webrtc e os do gerador de JNI que ele usa (org.jni_zero), que o
# JNI_OnLoad procura ao carregar a biblioteca. Sem isto o R8 os remove ou renomeia e o app fecha ao entrar na chamada
# ("JNI DETECTED ERROR: java_class == null").
-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
# JniZero.setJniClassLoader cita uma classe que o build do webrtc-sdk não inclui; o app não chama esse método.
-dontwarn org.jni_zero.JniZeroJni
