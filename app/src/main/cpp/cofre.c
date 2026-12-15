/*
 * Devolve a chave deste app para abrir as listas. A chave não está inteira em
 * lugar nenhum do APK: são três partes (saimo_chaves.h, gerado no build) que só
 * se juntam aqui. Ver SaimoCatalogos/docs/listas-cifradas.md.
 */
#include <jni.h>
#include "saimo_chaves.h"

#ifdef SAIMO_APP_CELULAR
#define PARTE_A CELULAR_A
#define PARTE_B CELULAR_B
#define PARTE_C CELULAR_C
#define ID CELULAR_ID
#else
#define PARTE_A TVBOX_A
#define PARTE_B TVBOX_B
#define PARTE_C TVBOX_C
#define ID TVBOX_ID
#endif

JNIEXPORT jbyteArray JNICALL
Java_br_com_saimo_tv_Chave_bytes(JNIEnv *env, jobject self) {
    (void) self;
    volatile const unsigned char *a = PARTE_A, *b = PARTE_B, *c = PARTE_C;
    jbyte chave[32];
    for (int i = 0; i < 32; i++) {
        unsigned char v = b[(i * 7 + 3) % 32];
        chave[i] = (jbyte) (c[i] ^ a[31 - i] ^ (unsigned char) ((v << 3) | (v >> 5)));
    }
    jbyteArray saida = (*env)->NewByteArray(env, 32);
    if (saida) (*env)->SetByteArrayRegion(env, saida, 0, 32, chave);
    for (int i = 0; i < 32; i++) ((volatile jbyte *) chave)[i] = 0;
    return saida;
}

JNIEXPORT jstring JNICALL
Java_br_com_saimo_tv_Chave_id(JNIEnv *env, jobject self) {
    (void) self;
    return (*env)->NewStringUTF(env, ID);
}
