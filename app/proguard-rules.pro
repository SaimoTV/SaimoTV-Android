# Mantém os nomes que aparecem nas pilhas de erro enviadas ao Saimo Monitor.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# OkHttp e Coil trazem as próprias regras; estas silenciam avisos de
# dependências opcionais que o app não usa.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
# Log de depuração não vai para o APK publicado: cada um custava montar a
# string a cada troca de canal, para ninguém ler. Avisos e erros ficam.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}

# Celular: as rotas do app de celular são carregadas por nome (Rotas.iniciar).
-keep class br.com.saimo.tv.celular.RotasDoCelular { public static ** INSTANCE; }

# Cofre: os nomes JNI precisam ficar como estão no cofre.c.
-keep class br.com.saimo.tv.Chave { native <methods>; }
