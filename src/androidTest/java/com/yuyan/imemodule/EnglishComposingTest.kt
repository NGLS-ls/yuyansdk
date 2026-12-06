package com.yuyan.imemodule

import android.view.KeyEvent
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.imemodule.service.InputDispatcher
import com.yuyan.inputmethod.RimeEngine
import com.yuyan.inputmethod.core.Rime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

/**
 * 英文联想非强制上屏回归测试：
 * - 验证键入 "ds" 时原始输入保留在 rawComposition 与候选项首位，不会强制变为 ".ds_store"
 * - 验证删除可顺畅退回并清空，不会卡在关联词上
 * - 验证非词库词、大小写、显式选词的行为正确
 */
class EnglishComposingTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun initEnv() {
            ImeTestEnv.ensureInitialized()
        }
    }

    @Before
    fun setUp() {
        ImeTestEnv.onMain {
            InputDispatcher.initImeSchema(CustomConstant.SCHEMA_EN)
            InputDispatcher.reset()
        }
    }

    @After
    fun tearDown() {
        ImeTestEnv.onMain {
            InputDispatcher.reset()
        }
    }

    private fun typeLowerAscii(text: String) {
        ImeTestEnv.onMain {
            RimeEngine.setCharCase(RimeEngine.MASK_CASE_LOWER)
            for (ch in text) {
                val keyCode = KeyEvent.KEYCODE_A + (ch.lowercaseChar() - 'a')
                val event = KeyEvent(0L, 0L, KeyEvent.ACTION_UP, keyCode, 0, 0)
                InputDispatcher.inputKeyCode(event)
                DictDecoder.updateDecodingCandidate()
            }
        }
    }

    private fun pressDelete() {
        ImeTestEnv.onMain {
            InputDispatcher.deleteAction()
            DictDecoder.updateDecodingCandidate()
        }
    }

    @Test
    fun dsDoesNotForceDsStoreAndDeleteExitsCleanly() {
        typeLowerAscii("ds")
        ImeTestEnv.onMain {
            assertEquals("ds", Rime.compositionText)
            assertEquals("ds", RimeEngine.rawComposition)
            assertEquals("", RimeEngine.showComposition)
            assertEquals("ds", DictDecoder.composingStrForCommit)
            assertFalse(DictDecoder.isCandidatesEmpty)
            assertEquals("ds", DictDecoder.getCandidate(0)?.text)
            assertNotEquals(".ds_store", DictDecoder.getCandidate(0)?.text)

            // 字典里的 ".ds_store" 仍保留在联想列表中供手动点选
            val dsStoreIdx = DictDecoder.candidates.indexOfFirst { it.text == ".ds_store" }
            assertTrue("Expected .ds_store in English suggestions", dsStoreIdx >= 1)
        }

        // 删除一个字符退回 "d"
        pressDelete()
        ImeTestEnv.onMain {
            assertEquals("d", RimeEngine.rawComposition)
            assertEquals("d", DictDecoder.composingStrForCommit)
            assertEquals("d", DictDecoder.getCandidate(0)?.text)
        }

        // 再删除一个字符完全退出输入状态
        pressDelete()
        ImeTestEnv.onMain {
            assertEquals("", RimeEngine.rawComposition)
            assertEquals("", DictDecoder.composingStrForCommit)
            assertTrue(DictDecoder.isCandidatesEmpty)
            assertTrue(InputDispatcher.isFinish)
        }
    }

    @Test
    fun selectCandidate0CommitsRawDsWhileExplicitSuggestionCommitsWord() {
        typeLowerAscii("ds")
        ImeTestEnv.onMain {
            val choice0 = DictDecoder.chooseDecodingCandidate(0)
            assertEquals("ds", choice0)
            assertTrue(DictDecoder.isCandidatesEmpty)
        }

        // 重新输入 "ds"，手动点选 ".ds_store"（或词库首条推荐词）
        typeLowerAscii("ds")
        ImeTestEnv.onMain {
            val idx = DictDecoder.candidates.indexOfFirst { it.text == ".ds_store" }
            assertTrue(idx >= 1)
            val chosen = DictDecoder.chooseDecodingCandidate(idx)
            assertEquals(".ds_store", chosen)
            assertTrue(DictDecoder.isCandidatesEmpty)
        }
    }

    @Test
    fun unknownEnglishWordPreservesRawCompositionAndCommitsCleanly() {
        typeLowerAscii("xzqjk")
        ImeTestEnv.onMain {
            assertEquals("xzqjk", RimeEngine.rawComposition)
            assertEquals("xzqjk", DictDecoder.composingStrForCommit)
            assertEquals("xzqjk", DictDecoder.getCandidate(0)?.text)
            val choice = DictDecoder.chooseDecodingCandidate(0)
            assertEquals("xzqjk", choice)
            assertEquals("", RimeEngine.rawComposition)
        }
    }

    @Test
    fun englishShiftAndCapsLockPreserveRawCase() {
        ImeTestEnv.onMain {
            RimeEngine.setCharCase(KeyEvent.META_SHIFT_ON)
            InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_D, 0, KeyEvent.META_SHIFT_ON))
            InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_S, 0, 0))
            DictDecoder.updateDecodingCandidate()
            assertEquals("Ds", RimeEngine.rawComposition)
            assertEquals("Ds", DictDecoder.composingStrForCommit)
            assertEquals("Ds", DictDecoder.getCandidate(0)?.text)

            InputDispatcher.reset()
            RimeEngine.setCharCase(KeyEvent.META_CAPS_LOCK_ON)
            InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_D, 0, KeyEvent.META_CAPS_LOCK_ON))
            InputDispatcher.inputKeyCode(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_S, 0, KeyEvent.META_CAPS_LOCK_ON))
            DictDecoder.updateDecodingCandidate()
            assertEquals("DS", RimeEngine.rawComposition)
            assertEquals("DS", DictDecoder.composingStrForCommit)
            assertEquals("DS", DictDecoder.getCandidate(0)?.text)
        }
    }
}
