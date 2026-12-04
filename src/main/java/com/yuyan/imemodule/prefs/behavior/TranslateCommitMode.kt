package com.yuyan.imemodule.prefs.behavior

import com.yuyan.imemodule.view.preference.ManagedPreference

enum class TranslateCommitMode {
    CommitOnly,
    CommitAndSend;

    companion object : ManagedPreference.StringLikeCodec<TranslateCommitMode> {
        override fun decode(raw: String): TranslateCommitMode =
            entries.firstOrNull { it.name == raw } ?: CommitOnly
    }
}
