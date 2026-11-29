
// ---------------------------------------------------------------------------
// TsBoard addition (GPL-3.0-or-later, same as swipe-library): lets Kotlin build
// a word trie from the keyboard's own dictionary. Appended to jni/swipe_jni.cpp
// by .github/workflows/build-swipe-native.yml
// ---------------------------------------------------------------------------
#include "swipe_decoder/trie.hpp"

#include <memory>
#include <mutex>
#include <unordered_map>

namespace {
std::mutex g_tsb_trie_mutex;
// key: the ITrie pointer that is handed to Kotlin (and given back in setMode)
std::unordered_map<jlong, std::unique_ptr<swipe_decoder::Trie>> g_tsb_tries;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_org_futo_ml_inference_SwipeTrie_nativeCreate(
    JNIEnv* env, jclass /* clazz */, jstring letters, jobjectArray words, jfloatArray freqs
) {
    if (!letters || !words || !freqs) return 0;
    const jsize n = env->GetArrayLength(words);
    if (env->GetArrayLength(freqs) != n) return 0;

    std::string letters_str = jstr_or_empty(env, letters);
    auto trie = std::make_unique<swipe_decoder::Trie>(letters_str);
    trie->reserve_nodes(static_cast<size_t>(n) * 2 + 16);

    jfloat* f = env->GetFloatArrayElements(freqs, nullptr);
    for (jsize i = 0; i < n; ++i) {
        auto jw = static_cast<jstring>(env->GetObjectArrayElement(words, i));
        if (!jw) continue;
        const char* c = env->GetStringUTFChars(jw, nullptr);
        if (c) {
            trie->insert(std::string(c), f[i]);
            env->ReleaseStringUTFChars(jw, c);
        }
        env->DeleteLocalRef(jw);
    }
    env->ReleaseFloatArrayElements(freqs, f, JNI_ABORT);

    LOGI("nativeCreate trie: %zu words", trie->size());
    jlong key = static_cast<jlong>(reinterpret_cast<uintptr_t>(trie->itrie()));
    std::lock_guard<std::mutex> lock(g_tsb_trie_mutex);
    g_tsb_tries[key] = std::move(trie);
    return key;
}

JNIEXPORT void JNICALL
Java_org_futo_ml_inference_SwipeTrie_nativeFree(JNIEnv* /* env */, jclass /* clazz */, jlong key) {
    std::lock_guard<std::mutex> lock(g_tsb_trie_mutex);
    g_tsb_tries.erase(key);
}

}  // extern "C"
