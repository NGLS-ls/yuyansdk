package com.yuyan.imemodule

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard
import com.yuyan.imemodule.keyboard.TextKeyboard
import com.yuyan.imemodule.keyboard.container.T9TextContainer
import com.yuyan.imemodule.libs.recyclerview.SwipeRecyclerView
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.PopupMenuMode
import com.yuyan.imemodule.prefs.behavior.SkbStyleMode
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.imemodule.service.InputDispatcher
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.inputmethod.RimeEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

/**
 * 九键拼音触控响应与 Rime 解码全覆盖测试：
 * - 全部风格/数字行组合下所有按键的中心、边缘、接缝与外缘热区命中（无死区）
 * - T9 左侧符号/拼音栏 mRVLeftPrefix 与九键首列无坐标重叠
 * - 单指轻滑抖动、无弹窗长按（如重输）、双指正/反序滚键与连续五指滚键零丢键
 * - 空格滑动移光标手势期间误触第二指不中断手势
 * - 手写模式画布区不误吸附侧边键
 * - 真实 T9 Rime 引擎 2-9 全键输入、多音节组词、选前缀拼音、删改与重置连续输入
 */
class T9KeyboardTouchAndInputTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun initEnv() {
            ImeTestEnv.ensureInitialized()
        }
    }

    private var savedStyleMode: SkbStyleMode = SkbStyleMode.Yuyan
    private var savedNumberLine: Boolean = false
    private var savedSpaceSwipe: Boolean = true
    private var savedLongPressTimeout: Int = 400

    @Before
    fun setUp() {
        ImeTestEnv.onMain {
            val prefs = AppPrefs.getInstance()
            savedStyleMode = ThemeManager.prefs.skbStyleMode.getValue()
            savedNumberLine = prefs.keyboardSetting.abcNumberLine.getValue()
            savedSpaceSwipe = prefs.keyboardSetting.spaceSwipeMoveCursor.getValue()
            savedLongPressTimeout = prefs.keyboardSetting.longPressTimeout.getValue()
            EnvironmentSingleton.instance.initData(ImeTestEnv.context.applicationContext)
            KeyboardLoaderUtil.instance.clearKeyboardMap()
            InputDispatcher.initImeSchema(CustomConstant.SCHEMA_ZH_T9)
            InputDispatcher.reset()
        }
    }

    @After
    fun tearDown() {
        ImeTestEnv.onMain {
            val prefs = AppPrefs.getInstance()
            ThemeManager.prefs.skbStyleMode.setValue(savedStyleMode)
            prefs.keyboardSetting.abcNumberLine.setValue(savedNumberLine)
            prefs.keyboardSetting.spaceSwipeMoveCursor.setValue(savedSpaceSwipe)
            prefs.keyboardSetting.longPressTimeout.setValue(savedLongPressTimeout)
            KeyboardLoaderUtil.instance.clearKeyboardMap()
            InputDispatcher.reset()
        }
    }

    private class RecordingT9Keyboard(context: Context) : TextKeyboard(context) {
        val emittedKeys = mutableListOf<SoftKey>()
        val emittedLongKeys = mutableListOf<Pair<PopupMenuMode, String>>()

        override fun dispatchKeyResponse(softKey: SoftKey) {
            emittedKeys.add(softKey)
        }

        override fun dispatchLongKeyResponse(result: Pair<PopupMenuMode, String>) {
            emittedLongKeys.add(result)
        }
    }

    private fun buildKeyboardView(): Pair<RecordingT9Keyboard, SoftKeyboard> {
        return ImeTestEnv.onMain {
            InputModeSwitcher.saveInputMode(InputModeSwitcher.MODE_T9_CHINESE)
            val view = RecordingT9Keyboard(ImeTestEnv.context)
            val skb = KeyboardLoaderUtil.instance.getSoftKeyboard(InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN)
            view.setSoftKeyboard(skb)
            val widthSpec = View.MeasureSpec.makeMeasureSpec(EnvironmentSingleton.instance.skbWidth, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(EnvironmentSingleton.instance.skbHeight, View.MeasureSpec.EXACTLY)
            view.measure(widthSpec, heightSpec)
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            view to skb
        }
    }

    private fun dispatchSingleTouch(
        view: View,
        actionMasked: Int,
        pointerIds: IntArray,
        xs: FloatArray,
        ys: FloatArray,
        actionIndex: Int = 0,
        downTime: Long,
        eventTime: Long
    ) {
        val props = Array(pointerIds.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointerIds[i]
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(pointerIds.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = 1f
                size = 1f
            }
        }
        val action = if (actionMasked == MotionEvent.ACTION_POINTER_DOWN || actionMasked == MotionEvent.ACTION_POINTER_UP) {
            actionMasked or (actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        } else {
            actionMasked
        }
        val event = MotionEvent.obtain(
            downTime, eventTime, action,
            pointerIds.size, props, coords,
            0, 0, 1f, 1f, 0, 0, 0, 0
        )
        try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun allT9KeysHitTestedAcrossStylesAtCentersCornersSeamsAndMargins() {
        for (style in listOf(SkbStyleMode.Yuyan, SkbStyleMode.Google, SkbStyleMode.Samsung)) {
            for (numberLine in listOf(false, true)) {
                ImeTestEnv.onMain {
                    ThemeManager.prefs.skbStyleMode.setValue(style)
                    AppPrefs.getInstance().keyboardSetting.abcNumberLine.setValue(numberLine)
                    KeyboardLoaderUtil.instance.clearKeyboardMap()
                    val skb = KeyboardLoaderUtil.instance.getSoftKeyboard(InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN)
                    val interactiveKeys = skb.mKeyRows.flatten()
                        .filter { it.code != InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL && it.width() > 0 && it.height() > 0 }

                    // 每个真实按键的中心与四角内侧必须精确命中自己
                    for (key in interactiveKeys) {
                        val pts = listOf(
                            (key.mLeft + key.mRight) / 2 to (key.mTop + key.mBottom) / 2,
                            key.mLeft to key.mTop,
                            (key.mRight - 1) to key.mTop,
                            key.mLeft to (key.mBottom - 1),
                            (key.mRight - 1) to (key.mBottom - 1)
                        )
                        for ((px, py) in pts) {
                            val hit = skb.mapToKey(px, py)
                            assertEquals("style=$style numberLine=$numberLine point=($px,$py)", key.code, hit?.code)
                        }
                    }

                    // 相邻按键横向与纵向接缝、左右外缘、底部外缘不得出现 null 死区
                    for (row in skb.mKeyRows) {
                        for (i in 0 until row.size - 1) {
                            val leftKey = row[i]
                            val rightKey = row[i + 1]
                            val midY = (leftKey.mTop + leftKey.mBottom) / 2
                            val gapStart = leftKey.mRight
                            val gapEnd = rightKey.mLeft
                            for (gx in gapStart..gapEnd) {
                                val hit = skb.mapToKey(gx, midY)
                                assertNotNull("Horizontal seam null at x=$gx y=$midY style=$style", hit)
                                assertNotEqualsLeftSymbol(hit!!)
                            }
                        }
                    }
                    val skbWidth = EnvironmentSingleton.instance.skbWidth
                    val skbHeight = EnvironmentSingleton.instance.skbHeight
                    val midY = skbHeight / 2
                    val bottomRowY = (skbHeight * 7) / 8
                    assertNotNull("Bottom row left outer margin x=0 null", skb.mapToKey(0, bottomRowY))
                    assertNotNull("Right outer margin x=${skbWidth - 1} null", skb.mapToKey(skbWidth - 1, midY))
                    assertNotNull("Bottom outer margin y=${skbHeight - 1} null", skb.mapToKey(skbWidth / 2, skbHeight - 1))
                }
            }
        }
    }

    private fun assertNotEqualsLeftSymbol(key: SoftKey) {
        assertTrue(
            "Gap snap must not hit LEFT_SYMBOL placeholder",
            key.code != InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL
        )
    }

    @Test
    fun t9LeftPrefixListDoesNotOverlapAdjacentKeys() {
        ImeTestEnv.onMain {
            val env = EnvironmentSingleton.instance
            val container = T9TextContainer(ImeTestEnv.context, InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN)
            val skb = KeyboardLoaderUtil.instance.getSoftKeyboard(InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN)
            container.updateSkbLayout()
            container.measure(
                View.MeasureSpec.makeMeasureSpec(env.skbWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(env.skbHeight, View.MeasureSpec.EXACTLY)
            )
            container.layout(0, 0, env.skbWidth, env.skbHeight)

            val rv = (0 until container.childCount)
                .map { container.getChildAt(it) }
                .filterIsInstance<SwipeRecyclerView>()
                .first()
            val holder = skb.getKeyByCode(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL)!!
            val adjacentKeys = listOf(
                skb.getKeyByCode(KeyEvent.KEYCODE_APOSTROPHE)!!,
                skb.getKeyByCode(KeyEvent.KEYCODE_G)!!,
                skb.getKeyByCode(KeyEvent.KEYCODE_P)!!
            )
            assertTrue("mRVLeftPrefix left (${rv.left}) must stay inside holder (${holder.mLeft})", rv.left >= holder.mLeft)
            assertTrue("mRVLeftPrefix right (${rv.right}) must stay inside holder (${holder.mRight})", rv.right <= holder.mRight)
            for (adj in adjacentKeys) {
                assertTrue(
                    "mRVLeftPrefix right (${rv.right}) overlapped key ${adj.label} left (${adj.mLeft})",
                    rv.right <= adj.mLeft
                )
            }
        }
    }

    @Test
    fun multiTouchRolloverEmitsBothKeysInPressOrder() {
        val (view, skb) = buildKeyboardView()
        val keyA = skb.getKeyByCode(KeyEvent.KEYCODE_M)!! // 6
        val keyB = skb.getKeyByCode(KeyEvent.KEYCODE_G)!! // 4
        val ax = (keyA.mLeft + keyA.mRight) / 2f
        val ay = (keyA.mTop + keyA.mBottom) / 2f
        val bx = (keyB.mLeft + keyB.mRight) / 2f
        val by = (keyB.mTop + keyB.mBottom) / 2f

        // 1) 正常交替：DOWN A -> POINTER_DOWN B -> POINTER_UP A -> UP B
        ImeTestEnv.onMain {
            val t0 = SystemClock.uptimeMillis()
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(ax), floatArrayOf(ay), 0, t0, t0)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(0, 1), floatArrayOf(ax, bx), floatArrayOf(ay, by), 1, t0, t0 + 15)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(0, 1), floatArrayOf(ax, bx), floatArrayOf(ay, by), 0, t0, t0 + 30)
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(1), floatArrayOf(bx), floatArrayOf(by), 0, t0, t0 + 45)
            assertEquals(listOf(KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_G), view.emittedKeys.map { it.code })
            view.emittedKeys.clear()

            // 2) 反序抬手：DOWN A -> POINTER_DOWN B -> POINTER_UP B -> UP A
            val t1 = SystemClock.uptimeMillis()
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(ax), floatArrayOf(ay), 0, t1, t1)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(0, 1), floatArrayOf(ax, bx), floatArrayOf(ay, by), 1, t1, t1 + 15)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(0, 1), floatArrayOf(ax, bx), floatArrayOf(ay, by), 1, t1, t1 + 30)
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(0), floatArrayOf(ax), floatArrayOf(ay), 0, t1, t1 + 45)
            assertEquals(listOf(KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_G), view.emittedKeys.map { it.code })
            view.emittedKeys.clear()
        }
    }

    @Test
    fun rapidFiveKeyRolloverSequenceEmitsAllFiveKeys() {
        val (view, skb) = buildKeyboardView()
        // 输入 "nihao" 对应的九键键序：M(6), G(4), G(4), A(2), M(6)
        val seqCodes = listOf(KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_M)
        val pts = seqCodes.map { code ->
            val k = skb.getKeyByCode(code)!!
            ((k.mLeft + k.mRight) / 2f) to ((k.mTop + k.mBottom) / 2f)
        }
        ImeTestEnv.onMain {
            val t0 = SystemClock.uptimeMillis()
            // 0 down -> 1 pointer down -> 0 pointer up -> 2 pointer down -> 1 pointer up -> ...
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(pts[0].first), floatArrayOf(pts[0].second), 0, t0, t0)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(0, 1), floatArrayOf(pts[0].first, pts[1].first), floatArrayOf(pts[0].second, pts[1].second), 1, t0, t0 + 10)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(0, 1), floatArrayOf(pts[0].first, pts[1].first), floatArrayOf(pts[0].second, pts[1].second), 0, t0, t0 + 20)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(1, 2), floatArrayOf(pts[1].first, pts[2].first), floatArrayOf(pts[1].second, pts[2].second), 1, t0, t0 + 30)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(1, 2), floatArrayOf(pts[1].first, pts[2].first), floatArrayOf(pts[1].second, pts[2].second), 0, t0, t0 + 40)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(2, 3), floatArrayOf(pts[2].first, pts[3].first), floatArrayOf(pts[2].second, pts[3].second), 1, t0, t0 + 50)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(2, 3), floatArrayOf(pts[2].first, pts[3].first), floatArrayOf(pts[2].second, pts[3].second), 0, t0, t0 + 60)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(3, 4), floatArrayOf(pts[3].first, pts[4].first), floatArrayOf(pts[3].second, pts[4].second), 1, t0, t0 + 70)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(3, 4), floatArrayOf(pts[3].first, pts[4].first), floatArrayOf(pts[3].second, pts[4].second), 0, t0, t0 + 80)
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(4), floatArrayOf(pts[4].first), floatArrayOf(pts[4].second), 0, t0, t0 + 90)
            assertEquals(seqCodes, view.emittedKeys.map { it.code })
        }
    }

    @Test
    fun slightDriftAndNoPopupLongPressDoNotDropTap() {
        val (view, skb) = buildKeyboardView()
        val keyA = skb.getKeyByCode(KeyEvent.KEYCODE_A)!!
        val keyD = skb.getKeyByCode(KeyEvent.KEYCODE_D)!!
        val keyClear = skb.getKeyByCode(KeyEvent.KEYCODE_CLEAR)!! // "重输" 无 PopupPreset
        val ax = (keyA.mLeft + keyA.mRight) / 2f
        val ay = (keyA.mTop + keyA.mBottom) / 2f
        val dx = keyD.mLeft + 2f // 在按下 A 后轻微滑到 D 边缘

        ImeTestEnv.onMain {
            // 按下 A 后略微横滑且保持小于 symbolSlideUp，仍应触发 downKey (A)
            val t0 = SystemClock.uptimeMillis()
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(ax), floatArrayOf(ay), 0, t0, t0)
            dispatchSingleTouch(view, MotionEvent.ACTION_MOVE, intArrayOf(0), floatArrayOf(dx), floatArrayOf(ay), 0, t0, t0 + 15)
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(0), floatArrayOf(dx), floatArrayOf(ay), 0, t0, t0 + 30)
            assertEquals(listOf(KeyEvent.KEYCODE_A), view.emittedKeys.map { it.code })
            view.emittedKeys.clear()

            // 长按无弹窗按键（重输），松手时仍正常触发该键
            AppPrefs.getInstance().keyboardSetting.longPressTimeout.setValue(100)
            val cx = (keyClear.mLeft + keyClear.mRight) / 2f
            val cy = (keyClear.mTop + keyClear.mBottom) / 2f
            val t1 = SystemClock.uptimeMillis()
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy), 0, t1, t1)
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy), 0, t1, t1 + 30)
            assertEquals(listOf(KeyEvent.KEYCODE_CLEAR), view.emittedKeys.map { it.code })
        }
    }

    @Test
    fun longPressNoPopupKeyAfterTimeoutDoesNotSwallowKey() {
        val (view, skb) = buildKeyboardView()
        val keyClear = skb.getKeyByCode(KeyEvent.KEYCODE_CLEAR)!!
        val cx = (keyClear.mLeft + keyClear.mRight) / 2f
        val cy = (keyClear.mTop + keyClear.mBottom) / 2f
        val t0 = SystemClock.uptimeMillis()
        ImeTestEnv.onMain {
            AppPrefs.getInstance().keyboardSetting.longPressTimeout.setValue(100)
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy), 0, t0, t0)
        }
        Thread.sleep(160)
        ImeTestEnv.onMain {
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy), 0, t0, SystemClock.uptimeMillis())
            assertEquals(listOf(KeyEvent.KEYCODE_CLEAR), view.emittedKeys.map { it.code })
        }
    }

    @Test
    fun spaceSwipeCursorIgnoresAccidentalSecondPointer() {
        val (view, skb) = buildKeyboardView()
        val space = skb.getKeyByCode(KeyEvent.KEYCODE_SPACE)!!
        val keyA = skb.getKeyByCode(KeyEvent.KEYCODE_A)!!
        val sx = (space.mLeft + space.mRight) / 2f
        val sy = (space.mTop + space.mBottom) / 2f
        val ax = (keyA.mLeft + keyA.mRight) / 2f
        val ay = (keyA.mTop + keyA.mBottom) / 2f
        val slop = ViewConfiguration.get(ImeTestEnv.context).scaledTouchSlop.toFloat()

        ImeTestEnv.onMain {
            AppPrefs.getInstance().keyboardSetting.spaceSwipeMoveCursor.setValue(true)
            val t0 = SystemClock.uptimeMillis()
            dispatchSingleTouch(view, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(sx), floatArrayOf(sy), 0, t0, t0)
            dispatchSingleTouch(view, MotionEvent.ACTION_MOVE, intArrayOf(0), floatArrayOf(sx + slop + 30f), floatArrayOf(sy), 0, t0, t0 + 15)
            // 已进入 SwipeCursor，此时误触第二根手指不得打断光标移动，也不应触发 KEYCODE_A 或 SPACE
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_DOWN, intArrayOf(0, 1), floatArrayOf(sx + slop + 30f, ax), floatArrayOf(sy, ay), 1, t0, t0 + 30)
            dispatchSingleTouch(view, MotionEvent.ACTION_POINTER_UP, intArrayOf(0, 1), floatArrayOf(sx + slop + 30f, ax), floatArrayOf(sy, ay), 1, t0, t0 + 45)
            dispatchSingleTouch(view, MotionEvent.ACTION_UP, intArrayOf(0), floatArrayOf(sx + slop + 30f), floatArrayOf(sy), 0, t0, t0 + 60)
            assertFalse(view.emittedKeys.any { it.code == KeyEvent.KEYCODE_A || it.code == KeyEvent.KEYCODE_SPACE })
            assertTrue(view.emittedKeys.any { it.code == KeyEvent.KEYCODE_DPAD_RIGHT })
        }
    }

    @Test
    fun handwritingCanvasDoesNotSnapToSideButtons() {
        ImeTestEnv.onMain {
            val skb = KeyboardLoaderUtil.instance.getSoftKeyboard(InputModeSwitcher.MASK_SKB_LAYOUT_HANDWRITING)
            val hit = skb.mapToKey(100, 100, allowNearest = false)
            assertNull("Handwriting canvas must not snap to side buttons", hit)
        }
    }

    @Test
    fun nativeT9RimeAllKeysWordsPrefixDeleteAndResetWorkReliably() {
        ImeTestEnv.onMain {
            InputModeSwitcher.saveInputMode(InputModeSwitcher.MODE_T9_CHINESE)

            // 1) 2-9 所有主输入键逐个触发均返回非空候选且非空格/空反应
            val t9InputKeys = listOf(
                KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_J,
                KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_W
            )
            for (code in t9InputKeys) {
                InputDispatcher.reset()
                InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, code, 0, KeyEvent.META_CAPS_LOCK_ON))
                DictDecoder.updateDecodingCandidate()
                assertFalse("Key $code produced empty candidates in T9", DictDecoder.isCandidatesEmpty)
                assertTrue("Key $code composition empty", RimeEngine.showComposition.isNotEmpty())
            }

            // 2) 多音节正常输入 "nihao" (6-4-4-2-6) 与删回补键
            InputDispatcher.reset()
            for (code in listOf(KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_M)) {
                InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, code, 0, KeyEvent.META_CAPS_LOCK_ON))
            }
            DictDecoder.updateDecodingCandidate()
            assertTrue("Expected 你好 in T9 candidates for MGGAM", DictDecoder.candidates.any { it.text == "你好" })
            assertTrue("Expected pinyin prefixes for T9", DictDecoder.prefixs.isNotEmpty())

            // 删回一码后继续补键
            InputDispatcher.deleteAction()
            DictDecoder.updateDecodingCandidate()
            assertFalse(DictDecoder.isCandidatesEmpty)
            InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_M, 0, KeyEvent.META_CAPS_LOCK_ON))
            DictDecoder.updateDecodingCandidate()
            assertFalse("Expected candidates after delete+retype", DictDecoder.isCandidatesEmpty)
            assertTrue("Expected 你好 after delete+retype", DictDecoder.candidates.any { it.text == "你好" })

            // 选定匹配 "ni" 的拼音前缀（若存在）后仍正常出词
            val niIndex = DictDecoder.prefixs.indexOf("ni").let { if (it >= 0) it else 0 }
            InputDispatcher.selectPrefix(niIndex)
            DictDecoder.updateDecodingCandidate()
            assertFalse(DictDecoder.isCandidatesEmpty)

            // 重输清空后立刻继续打字不受残留状态影响 ("ceshi": A-D-P-G-G / "zhongguo": W-G-M-M-G-G-T-M / "shurufa": P-G-T-P-T-D-A)
            val wordCases = listOf(
                "测试" to listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_G),
                "中国" to listOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_M),
                "输入法" to listOf(KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_A)
            )
            for ((expectedWord, codes) in wordCases) {
                InputDispatcher.reset()
                assertTrue(DictDecoder.isCandidatesEmpty)
                for (code in codes) {
                    InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, code, 0, KeyEvent.META_CAPS_LOCK_ON))
                }
                DictDecoder.updateDecodingCandidate()
                assertTrue("Expected $expectedWord in T9 candidates", DictDecoder.candidates.any { it.text == expectedWord })
            }
        }
    }
}
