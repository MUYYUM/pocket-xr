#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <string.h>
#include "rs.h"

static pthread_once_t g_rs_once = PTHREAD_ONCE_INIT;

static void init_rs_once(void) {
    reed_solomon_init();
    /* Force oblas GF(2^8) table initialization safely before concurrent codec calls */
    reed_solomon *warm = reed_solomon_new(1, 1);
    if (warm) {
        reed_solomon_release(warm);
    }
}

static reed_solomon *init_rs_on_stack(uint8_t *stackBuf, size_t stackCap, int ds, int ps) {
    size_t need = reed_solomon_bufsize(ds, ps);
    if (need > stackCap) return NULL;
    return reed_solomon_new_static(stackBuf, need, ds, ps);
}

JNIEXPORT jboolean JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamRs_nativeEncode(
    JNIEnv *env, jclass clazz,
    jint dataCount, jint parityCount, jint shardSize, jbyteArray flatShards) {
    (void)clazz;
    pthread_once(&g_rs_once, init_rs_once);

    if (!flatShards || dataCount <= 0 || parityCount <= 0 || shardSize <= 0 ||
        dataCount + parityCount > DATA_SHARDS_MAX) {
        return JNI_FALSE;
    }
    const int totalShards = dataCount + parityCount;
    const jsize arrLen = (*env)->GetArrayLength(env, flatShards);
    if (arrLen < totalShards * shardSize) {
        return JNI_FALSE;
    }

    uint8_t rsStack[4096];
    reed_solomon *rs = init_rs_on_stack(rsStack, sizeof(rsStack), dataCount, parityCount);
    if (!rs) return JNI_FALSE;

    const int paddedBs = reed_solomon_padded_size(shardSize);
    uint8_t *arena = (uint8_t *)reed_solomon_aligned_alloc((size_t)totalShards * (size_t)paddedBs);
    if (!arena) return JNI_FALSE;
    memset(arena, 0, (size_t)totalShards * (size_t)paddedBs);

    uint8_t *shards[DATA_SHARDS_MAX];
    for (int i = 0; i < totalShards; i++) {
        shards[i] = arena + (size_t)i * (size_t)paddedBs;
    }
    for (int i = 0; i < dataCount; i++) {
        (*env)->GetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (jbyte *)shards[i]);
    }

    const int rc = reed_solomon_encode(rs, shards, totalShards, paddedBs);
    if (rc == 0) {
        for (int i = dataCount; i < totalShards; i++) {
            (*env)->SetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (const jbyte *)shards[i]);
        }
    }
    reed_solomon_free(arena);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_hayeco_flipspaces_streamlink_StreamRs_nativeDecode(
    JNIEnv *env, jclass clazz,
    jint dataCount, jint parityCount, jint shardSize, jbyteArray flatShards, jbyteArray marks) {
    (void)clazz;
    pthread_once(&g_rs_once, init_rs_once);

    if (!flatShards || !marks || dataCount <= 0 || parityCount <= 0 || shardSize <= 0 ||
        dataCount + parityCount > DATA_SHARDS_MAX) {
        return JNI_FALSE;
    }
    const int totalShards = dataCount + parityCount;
    if ((*env)->GetArrayLength(env, flatShards) < totalShards * shardSize ||
        (*env)->GetArrayLength(env, marks) < totalShards) {
        return JNI_FALSE;
    }

    uint8_t marksBuf[DATA_SHARDS_MAX];
    (*env)->GetByteArrayRegion(env, marks, 0, totalShards, (jbyte *)marksBuf);
    int missing = 0;
    for (int i = 0; i < totalShards; i++) {
        if (marksBuf[i] != 0) {
            marksBuf[i] = 1;
            missing++;
        }
    }
    if (missing == 0) return JNI_TRUE;
    if (missing > parityCount) return JNI_FALSE;

    uint8_t rsStack[4096];
    reed_solomon *rs = init_rs_on_stack(rsStack, sizeof(rsStack), dataCount, parityCount);
    if (!rs) return JNI_FALSE;

    const int paddedBs = reed_solomon_padded_size(shardSize);
    uint8_t *arena = (uint8_t *)reed_solomon_aligned_alloc((size_t)totalShards * (size_t)paddedBs);
    if (!arena) return JNI_FALSE;
    memset(arena, 0, (size_t)totalShards * (size_t)paddedBs);

    uint8_t *shards[DATA_SHARDS_MAX];
    for (int i = 0; i < totalShards; i++) {
        shards[i] = arena + (size_t)i * (size_t)paddedBs;
        if (marksBuf[i] == 0) {
            (*env)->GetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (jbyte *)shards[i]);
        }
    }

    const int rc = reed_solomon_decode(rs, shards, marksBuf, totalShards, paddedBs);
    if (rc == 0) {
        for (int i = 0; i < dataCount; i++) {
            if (marksBuf[i] != 0) {
                (*env)->SetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (const jbyte *)shards[i]);
            }
        }
    }
    reed_solomon_free(arena);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}
