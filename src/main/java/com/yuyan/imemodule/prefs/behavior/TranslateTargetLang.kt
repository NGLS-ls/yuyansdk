package com.yuyan.imemodule.prefs.behavior

import com.yuyan.imemodule.view.preference.ManagedPreference

enum class TranslateTargetLang(
    val displayName: String,
    val edgeCode: String,
    val baiduCode: String
) {
    EN("英语", "en", "en"),
    JA("日语", "ja", "jp"),
    KO("韩语", "ko", "kor"),
    ZH_TW("繁体中文", "zh-Hant", "cht"),
    FR("法语", "fr", "fra"),
    DE("德语", "de", "de"),
    ES("西班牙语", "es", "spa"),
    RU("俄语", "ru", "ru");

    companion object : ManagedPreference.StringLikeCodec<TranslateTargetLang> {
        override fun decode(raw: String): TranslateTargetLang =
            entries.firstOrNull { it.name == raw } ?: EN
    }
}
