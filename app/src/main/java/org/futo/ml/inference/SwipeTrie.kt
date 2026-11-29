// SPDX-License-Identifier: GPL-3.0-or-later
package org.futo.ml.inference

/**
 * Word list for the swipe decoder, built natively (see tools/swipe/tsboard_trie_jni.cpp).
 * [create] returns a handle that is given to [SwipeDecoder.setMode] in `tries`.
 */
object SwipeTrie {
    init {
        System.loadLibrary("swipe_jni")
    }

    /** @param letters the letters of the layout, words may only consist of these (case is ignored) */
    fun create(letters: String, words: Array<String>, frequencies: FloatArray): Long =
        nativeCreate(letters, words, frequencies)

    fun free(handle: Long) {
        if (handle != 0L) nativeFree(handle)
    }

    @JvmStatic private external fun nativeCreate(letters: String, words: Array<String>, freqs: FloatArray): Long
    @JvmStatic private external fun nativeFree(handle: Long)
}
