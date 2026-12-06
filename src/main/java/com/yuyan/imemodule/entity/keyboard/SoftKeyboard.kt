package com.yuyan.imemodule.entity.keyboard

import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.singleton.EnvironmentSingleton
/**
 * Class used to represent a soft keyboard definition, including the height, the
 * background image, the image for high light, the keys, etc.
 * 一个软件盘的定义，包括按键的排列布局，宽度高度。
 * The width of the soft keyboard. 键盘的宽度
 * The height of the soft keyboard. 键盘的高度
 */
class SoftKeyboard(var mKeyRows: List<List<SoftKey>>) {
    // 按键左右间隔距离
    val keyXMargin = EnvironmentSingleton.instance.keyXMargin
    // 按键上下间隔距离
    val keyYMargin = EnvironmentSingleton.instance.keyYMargin
    /**
     * 根据坐标查找按键，如果坐标在某个按键区域内，就返回这个按键；
     * 当 [allowNearest] 为 true 且坐标落在边距/舍入缝隙时，返回距离最近的按键。
     */
    fun mapToKey(x: Int, y: Int, allowNearest: Boolean = true): SoftKey? {
        for (element in mKeyRows) {
            for (sKey in element) {
                if (sKey.mLeft <= x && sKey.mTop <= y && sKey.mRight > x && sKey.mBottom > y) return sKey
            }
        }
        if (!allowNearest) return null
        val maxSnapPx = maxOf(keyXMargin, keyYMargin) * 4 + 32
        val maxSnapDistSq = maxSnapPx.toLong() * maxSnapPx
        var nearestKey: SoftKey? = null
        var minDistSq = Long.MAX_VALUE
        for (element in mKeyRows) {
            for (sKey in element) {
                if (sKey.code == InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL) continue
                if (sKey.mRight <= sKey.mLeft || sKey.mBottom <= sKey.mTop) continue
                val dx = when {
                    x < sKey.mLeft -> sKey.mLeft - x
                    x >= sKey.mRight -> x - (sKey.mRight - 1)
                    else -> 0
                }.toLong()
                val dy = when {
                    y < sKey.mTop -> sKey.mTop - y
                    y >= sKey.mBottom -> y - (sKey.mBottom - 1)
                    else -> 0
                }.toLong()
                val distSq = dx * dx + dy * dy
                if (distSq <= maxSnapDistSq && distSq < minDistSq) {
                    minDistSq = distSq
                    nearestKey = sKey
                }
            }
        }
        return nearestKey
    }

    /**
     * 根据code值查询按键，由于符号键无code&部分键盘可能存在重复键，因此该方式可能无法精确查询。
     */
    fun getKeyByCode(code: Int): SoftKey? {
        for (keyRow in mKeyRows) {
            for (sKey in keyRow) {
                if (sKey.code == code) return sKey
            }
        }
        return null
    }
}
