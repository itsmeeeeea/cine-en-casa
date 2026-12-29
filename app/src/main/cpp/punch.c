#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <linux/falloc.h>
#include <unistd.h>

/*
 * Libera el espacio de un tramo de un archivo sin cambiar su tamaño (Java no puede hacerlo).
 * Lo usa la descarga directa al disco. Devuelve 0 o el código de error.
 */
JNIEXPORT jint JNICALL
Java_es_paco_cine_data_Punch_punch(JNIEnv *env, jobject self, jstring path, jlong offset, jlong length) {
    (void) self;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (p == NULL) return ENOMEM;
    int fd = open(p, O_RDWR | O_CLOEXEC | O_LARGEFILE);
    int err = fd < 0 ? errno : 0;
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (fd < 0) return err;
    int r = fallocate64(fd, FALLOC_FL_PUNCH_HOLE | FALLOC_FL_KEEP_SIZE, offset, length);
    err = r == 0 ? 0 : errno;
    close(fd);
    return err;
}
