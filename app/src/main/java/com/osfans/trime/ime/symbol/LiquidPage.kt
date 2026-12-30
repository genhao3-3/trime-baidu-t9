/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.symbol

import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.google.android.flexbox.FlexDirection
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayoutManager
import com.osfans.trime.daemon.RimeConnection
import com.osfans.trime.daemon.launchOnReady
import com.osfans.trime.data.SymbolHistory
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ThemeScope
import com.osfans.trime.data.theme.model.LiquidKeyboard
import com.osfans.trime.ime.broadcast.EnterKeyDisplayDelegate
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.fork.RecentMixedView
import com.osfans.trime.ime.fork.StickerPageView
import com.osfans.trime.ime.fork.StickerPickerActivity
import com.osfans.trime.ime.fork.StickerStore
import com.osfans.trime.ime.keyboard.CommonKeyboardActionListener
import com.osfans.trime.ime.page.InputBarSpec
import com.osfans.trime.ime.page.InputNavigator
import com.osfans.trime.ime.page.InputPage
import com.osfans.trime.ime.page.InputRoute
import com.osfans.trime.ime.page.PageRetention
import com.osfans.trime.ime.popup.PopupDelegate
import org.kodein.di.DI
import org.kodein.di.instance
import java.io.File

class LiquidPage(di: DI) :
    InputPage(di),
    InputBroadcastReceiver {
    private val service: TrimeInputMethodService by instance()
    private val rime: RimeConnection by instance()
    private val scope: ThemeScope by instance()
    private val navigator: InputNavigator by instance()
    private val commonKeyboardActionListener: CommonKeyboardActionListener by instance()
    private val popup: PopupDelegate by instance()
    private val enterKeyDisplay: EnterKeyDisplayDelegate by instance()

    private lateinit var liquidLayout: LiquidLayout
    private var stickerPageView: StickerPageView? = null
    private var recentMixedView: RecentMixedView? = null
    private val symbolHistory = SymbolHistory(180)
    var currentDataType: LiquidKeyboard.DataType = LiquidKeyboard.DataType.SINGLE
        private set

    /**
     * Display tab: theme keyboards plus the synthetic 我的表情 tab.
     * The first four （最近/热门/笑脸/我的表情） are reorderable in settings
     * (yuyan logic); remaining symbol tabs keep theme order after them.
     */
    data class DisplayTab(
        val id: String,
        val label: String,
        val type: LiquidKeyboard.DataType?,
        val themeIndex: Int,
    )

    private var displayTabs: List<DisplayTab> = emptyList()
    private var currentTabId: String? = null

    private fun buildDisplayTabs(): List<DisplayTab> {
        val keyboards = scope.theme.liquidKeyboard.keyboards
        val labelOverride = mapOf(
            "history" to "最近",
            "emoji" to "热门",
            "emoji_full" to "笑脸",
        )
        val themeTabs = keyboards.mapIndexed { index, kb ->
            DisplayTab(kb.id, labelOverride[kb.id] ?: kb.name, kb.type, index)
        }
        val stickersTab = DisplayTab(STICKERS_ID, "我的表情", null, -1)
        val all = themeTabs + stickersTab
        val byId = all.associateBy { it.id }
        val prefs = AppPrefs.defaultInstance().keyboard
        val orderedIds = listOf(
            prefs.emojiTab1.getValue(),
            prefs.emojiTab2.getValue(),
            prefs.emojiTab3.getValue(),
            prefs.emojiTab4.getValue(),
        )
        val front = mutableListOf<DisplayTab>()
        for (id in orderedIds) {
            val tab = byId[id]
            if (tab != null && front.none { it.id == id }) front += tab
        }
        // Fill any missing of the four, then the rest in theme order.
        for (id in listOf("history", "emoji", "emoji_full", STICKERS_ID)) {
            val tab = byId[id]
            if (tab != null && front.none { it.id == id }) front += tab
        }
        val rest = all.filter { tab -> front.none { it.id == tab.id } }
        return front + rest
    }

    private fun refreshTabs() {
        displayTabs = buildDisplayTabs()
        liquidLayout.tabsUi.setTags(
            displayTabs.map {
                LiquidKeyboard.Tag(it.label, it.type ?: LiquidKeyboard.DataType.SINGLE)
            },
        )
    }

    /** Index in display tabs for a preset-key option (id, label or type name). */
    fun indexOfOption(arg: String): Int {
        if (displayTabs.isEmpty()) displayTabs = buildDisplayTabs()
        return displayTabs.indexOfFirst { tab ->
        tab.id == arg || tab.label == arg ||
            runCatching { LiquidKeyboard.DataType.valueOf(arg.uppercase()) }.getOrNull() == tab.type
        }
    }

    private fun onStickerClick(file: File) {
        if (service.commitSticker(file)) {
            StickerStore.recordRecent(context, file)
        }
    }

    private val adapter by lazy {
        LiquidAdapter(scope) {
            when (currentDataType) {
                LiquidKeyboard.DataType.SYMBOL -> triggerSymbolInput(this.altText)

                LiquidKeyboard.DataType.TABS -> {
                    val realPosition = displayTabs.indexOfFirst { it.label == this.text }
                    if (realPosition >= 0) setDataByIndex(realPosition)
                }

                else -> {
                    service.commitText(this.text)
                    if (currentDataType != LiquidKeyboard.DataType.HISTORY) {
                        symbolHistory.insert(this.text)
                        symbolHistory.save()
                    }
                }
            }
        }
    }

    private val mainLayoutManager by lazy {
        FlexboxLayoutManager(context).apply {
            flexDirection = FlexDirection.ROW
            flexWrap = FlexWrap.WRAP
        }
    }

    override val route: InputRoute
        get() = InputRoute.Liquid

    override val retention: PageRetention
        get() = PageRetention.Retained

    override fun contentView(): View =
        LiquidLayout(context, scope, commonKeyboardActionListener, service, popup, enterKeyDisplay).apply {
            liquidLayout = this
            // Synthetic pages live beside the symbol list inside the same root.
            val stickers = StickerPageView(
                context,
                onStickerClick = { file -> onStickerClick(file) },
                onAddClick = {
                    try {
                        service.startActivity(
                            Intent(service, StickerPickerActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    } catch (e: Exception) {
                        // Picker unavailable; stay on the page.
                    }
                },
            ).apply { visibility = View.GONE }
            stickerPageView = stickers
            root.addView(
                stickers,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            val recent = RecentMixedView(
                context,
                onStickerClick = { file -> onStickerClick(file) },
                onTextClick = { text -> service.commitText(text) },
            ).apply { visibility = View.GONE }
            recentMixedView = recent
            root.addView(
                recent,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            refreshTabs()
            tabsUi.setOnTabClickListener { i ->
                setDataByIndex(i)
            }
            recyclerView.apply {
                layoutManager = mainLayoutManager
                this.adapter = this@LiquidPage.adapter
            }
        }

    override fun barSpec(): InputBarSpec = InputBarSpec(
        showTitle = false,
        external = liquidLayout.tabsUi.root,
    )

    override fun onShown() {
        // The page is retained, so its fixed keys may be stale from a previous
        // editor's enter-key action.
        if (::liquidLayout.isInitialized) {
            liquidLayout.invalidateAllKeys()
            // Tab order / theme may have changed while retained; rebuild and
            // restore the current tab (also refreshes stickers/recent).
            val keepId = currentTabId
            refreshTabs()
            val index = displayTabs.indexOfFirst { it.id == keepId }
            if (index >= 0) setDataByIndex(index)
        }
    }

    override fun onHidden() {
        // Fixed-key previews live in the shared popup delegate. Drop them now
        // so a main-keyboard key with the same index can't reuse that entry.
        popup.dismissAll()
    }

    override fun onEnterKeyLabelUpdate(label: String) {
        if (::liquidLayout.isInitialized) liquidLayout.invalidateAllKeys()
    }

    override fun refreshColors() {
        if (::liquidLayout.isInitialized) liquidLayout.refreshColors()
    }

    fun setDataByIndex(i: Int) {
        if (displayTabs.isEmpty()) refreshTabs()
        val tab = displayTabs.getOrNull(i) ?: return
        currentTabId = tab.id
        currentDataType = tab.type ?: LiquidKeyboard.DataType.SINGLE
        liquidLayout.tabsUi.activateTab(i)
        when {
            tab.id == STICKERS_ID -> {
                liquidLayout.recyclerView.visibility = View.GONE
                recentMixedView?.visibility = View.GONE
                stickerPageView?.visibility = View.VISIBLE
                stickerPageView?.refresh()
            }

            tab.type == LiquidKeyboard.DataType.HISTORY -> {
                // 最近混排：custom stickers first, recent emoji/symbols after.
                liquidLayout.recyclerView.visibility = View.GONE
                stickerPageView?.visibility = View.GONE
                recentMixedView?.visibility = View.VISIBLE
                symbolHistory.load()
                recentMixedView?.refresh(symbolHistory.toOrderedList())
            }

            else -> {
                stickerPageView?.visibility = View.GONE
                recentMixedView?.visibility = View.GONE
                liquidLayout.recyclerView.visibility = View.VISIBLE
                val data = scope.theme.liquidKeyboard.getDataByIndex(tab.themeIndex)
                submitData(data)
            }
        }
    }

    private fun submitData(data: List<LiquidKeyboard.KeyItem>) {
        adapter.submitList(data)
    }

    private fun triggerSymbolInput(symbol: String) {
        rime.launchOnReady {
            val (isAsciiMode, isAsciiPunch) = it.statusCached.run { isAsciiMode to isAsciiPunct }
            if (isAsciiMode) it.setRuntimeOption("ascii_mode", false)
            if (isAsciiPunch) it.setRuntimeOption("ascii_punch", false)
            it.clearComposition()
            it.simulateKeySequence(symbol)
            if (isAsciiPunch) it.setRuntimeOption("ascii_punct", true)
            ContextCompat.getMainExecutor(service).execute {
                navigator.resetTo(InputRoute.Keyboard)
            }
        }
    }

    companion object {
        const val STICKERS_ID = "stickers"
    }
}
