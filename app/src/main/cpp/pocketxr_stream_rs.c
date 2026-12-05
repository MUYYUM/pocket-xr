#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "rs.h"

#define RS_CACHE_DATA_MAX 16
#define RS_CACHE_PARITY_MAX 3

typedef struct {
    reed_solomon *cache[RS_CACHE_DATA_MAX + 1][RS_CACHE_PARITY_MAX + 1];
    uint8_t *arena;
    size_t arenaCap;
} RsThreadState;

static pthread_once_t g_rs_once = PTHREAD_ONCE_INIT;
static pthread_key_t g_tls_key;
static int g_tls_ready = 0;

static void free_tls_state(void *ptr) {
    RsThreadState *st = (RsThreadState *)ptr;
    if (!st) return;
    for (int d = 0; d <= RS_CACHE_DATA_MAX; d++) {
        for (int p = 0; p <= RS_CACHE_PARITY_MAX; p++) {
            if (st->cache[d][p]) {
                reed_solomon_release(st->cache[d][p]);
                st->cache[d][p] = NULL;
            }
        }
    }
    if (st->arena) {
        reed_solomon_free(st->arena);
        st->arena = NULL;
        st->arenaCap = 0;
    }
    free(st);
}

static void init_rs_once(void) {
    reed_solomon_init();
    /* Force oblas GF(2^8) table initialization safely before concurrent codec calls */
    reed_solomon *warm = reed_solomon_new(1, 1);
    if (warm) {
        reed_solomon_release(warm);
    }
    if (pthread_key_create(&g_tls_key, free_tls_state) == 0) {
        g_tls_ready = 1;
    }
}

static RsThreadState *get_tls_state(void) {
    if (!g_tls_ready) return NULL;
    RsThreadState *st = (RsThreadState *)pthread_getspecific(g_tls_key);
    if (!st) {
        st = (RsThreadState *)calloc(1, sizeof(RsThreadState));
        if (!st) return NULL;
        if (pthread_setspecific(g_tls_key, st) != 0) {
            free(st);
            return NULL;
        }
    }
    return st;
}

static reed_solomon *acquire_rs(RsThreadState *st, uint8_t *stackBuf, size_t stackCap, int ds, int ps) {
    if (st && ds >= 1 && ds <= RS_CACHE_DATA_MAX && ps >= 1 && ps <= RS_CACHE_PARITY_MAX) {
        reed_solomon *cached = st->cache[ds][ps];
        if (!cached) {
            cached = reed_solomon_new(ds, ps);
            st->cache[ds][ps] = cached;
        }
        if (cached) return cached;
    }
    size_t need = reed_solomon_bufsize(ds, ps);
    if (need > stackCap) return NULL;
    return reed_solomon_new_static(stackBuf, need, ds, ps);
}

static uint8_t *acquire_arena(RsThreadState *st, size_t needBytes, int *outOwned) {
    if (st) {
        if (st->arenaCap < needBytes) {
            uint8_t *next = (uint8_t *)reed_solomon_aligned_alloc(needBytes);
            if (!next) return NULL;
            if (st->arena) reed_solomon_free(st->arena);
            st->arena = next;
            st->arenaCap = needBytes;
        }
        *outOwned = 0;
        return st->arena;
    }
    *outOwned = 1;
    return (uint8_t *)reed_solomon_aligned_alloc(needBytes);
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

    RsThreadState *st = get_tls_state();
    uint8_t rsStack[4096];
    reed_solomon *rs = acquire_rs(st, rsStack, sizeof(rsStack), dataCount, parityCount);
    if (!rs) return JNI_FALSE;

    const int paddedBs = reed_solomon_padded_size(shardSize);
    const size_t arenaNeed = (size_t)totalShards * (size_t)paddedBs;
    int ownArena = 0;
    uint8_t *arena = acquire_arena(st, arenaNeed, &ownArena);
    if (!arena) return JNI_FALSE;

    uint8_t *shards[DATA_SHARDS_MAX];
    for (int i = 0; i < totalShards; i++) {
        shards[i] = arena + (size_t)i * (size_t)paddedBs;
    }
    for (int i = 0; i < dataCount; i++) {
        (*env)->GetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (jbyte *)shards[i]);
        if (paddedBs > shardSize) {
            memset(shards[i] + shardSize, 0, (size_t)(paddedBs - shardSize));
        }
    }
    for (int i = dataCount; i < totalShards; i++) {
        memset(shards[i], 0, (size_t)paddedBs);
    }

    const int rc = reed_solomon_encode(rs, shards, totalShards, paddedBs);
    if (rc == 0) {
        for (int i = dataCount; i < totalShards; i++) {
            (*env)->SetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (const jbyte *)shards[i]);
        }
    }
    if (ownArena) {
        reed_solomon_free(arena);
    }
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

    RsThreadState *st = get_tls_state();
    uint8_t rsStack[4096];
    reed_solomon *rs = acquire_rs(st, rsStack, sizeof(rsStack), dataCount, parityCount);
    if (!rs) return JNI_FALSE;

    const int paddedBs = reed_solomon_padded_size(shardSize);
    const size_t arenaNeed = (size_t)totalShards * (size_t)paddedBs;
    int ownArena = 0;
    uint8_t *arena = acquire_arena(st, arenaNeed, &ownArena);
    if (!arena) return JNI_FALSE;

    uint8_t *shards[DATA_SHARDS_MAX];
    for (int i = 0; i < totalShards; i++) {
        shards[i] = arena + (size_t)i * (size_t)paddedBs;
        if (marksBuf[i] == 0) {
            (*env)->GetByteArrayRegion(env, flatShards, i * shardSize, shardSize, (jbyte *)shards[i]);
            if (paddedBs > shardSize) {
                memset(shards[i] + shardSize, 0, (size_t)(paddedBs - shardSize));
            }
        } else {
            memset(shards[i], 0, (size_t)paddedBs);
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
    if (ownArena) {
        reed_solomon_free(arena);
    }
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}
