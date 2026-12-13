package com.github.bunnyi116.malilibui.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.WeakHashMap;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.GuiRenderLayerEditBase;
import fi.dy.masa.malilib.gui.GuiScrollBar;
import fi.dy.masa.malilib.gui.GuiTextFieldGeneric;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.IButtonActionListener;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.gui.widgets.WidgetDropDownList;
import fi.dy.masa.malilib.gui.widgets.WidgetSearchBar;
import fi.dy.masa.malilib.gui.widgets.WidgetListBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListConfigOptionsBase;
import fi.dy.masa.malilib.gui.wrappers.TextFieldWrapper;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.util.GuiUtils;
import fi.dy.masa.malilib.util.data.ModInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import com.github.bunnyi116.malilibui.MalilibUiMod;
import com.github.bunnyi116.malilibui.config.UiConfigs;
import com.github.bunnyi116.malilibui.mixin.accessor.ButtonBaseAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.GuiBaseAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.GuiConfigsBaseAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.GuiListBaseAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.GuiScrollBarAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.WidgetListBaseAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.WidgetListConfigOptionsBaseAccessor;
import com.github.bunnyi116.malilibui.mixin.accessor.WidgetDropDownListAccessor;
import net.fabricmc.loader.api.FabricLoader;

/**
 * 本模组的核心：接收 malilib 的原始界面，重新排布为
 * “左侧 TAB 导航 + 右侧内容区”，并绘制新的界面装饰。
 *
 * <p>会接管两类界面：</p>
 * <ul>
 *   <li>{@link GuiConfigsBase}：常规 masa 配置界面。选项列表控件会被移动
 *       （并在需要时重建）到内容区，搜索框与配置行随之重新布局。</li>
 *   <li>{@link GuiRenderLayerEditBase}：“渲染层”编辑器界面（例如 litematica 的
 *       {@code GuiRenderLayer}）。TAB 按钮被移到左侧导航栏，其余控件整体平移到内容区。</li>
 * </ul>
 *
 * <p>原始 TAB 按钮对象保持存活，仅移动位置；其点击回调仍执行原来的切换逻辑。
 * 由于 masa 模组切换 TAB 时会再次调用 {@code initGui()}，
 * 布局会在每帧渲染前按需重新应用。</p>
 */
public final class ConfigScreenManager {
    private static final java.util.Map<GuiBase, Integer> PENDING_TAB = new java.util.WeakHashMap<>();
    private static final Map<String, Integer> LAST_TAB = new HashMap<>();
    private static final java.util.Set<GuiBase> TAB_RESTORED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final Map<ButtonBase, Boolean> TAB_WRAPPED = new java.util.WeakHashMap<>();
    /** Hana 版 Litematica Printer（新 UI）内部页面保持原生布局，侧栏入口仍可跳转。 */
    private static final String HANA_PRINTER_MOD_ID = "litematica-printer";
    /** r1 起外层包装模组的 id；子模组仍是 litematica-printer，这里一并识别。 */
    private static final String HANA_PRINTER_WRAPPER_MOD_ID = "litematica-printer-wrapper";
    /** beta 版本线：beta29 起为新 UI；bunnyi 用 1.2.4-bunnyi116，不含 beta 标记。 */
    private static final String HANA_BETA_MARKER = "beta";
    private static final int HANA_BETA_MIN = 29;
    /** dev 版本线：dev446 是最后一个旧 UI 版，dev447 及以后按新 UI 处理。 */
    private static final String HANA_DEV_MARKER = "dev";
    private static final int HANA_DEV_LAST = 446;
    /** r 版本线：新版号形如 0.7.2.1-Hana-r1，-hana-r 后跟数字即为新 UI。 */
    private static final String HANA_R_MARKER = "-hana-r";
    private static Boolean hanaPrinterDetected;
    private static String ACTIVE_MOD_ID;
    private static GuiBase ACTIVE_CONFIG_SCREEN;
    private static boolean treeBarHovered;
    /**
     * 极小窗口的保护阈值：低于此尺寸时才放弃重制布局（正常缩放不会触发）。
     */
    private static final int MIN_SCREEN_W = 240;
    private static final int MIN_SCREEN_H = 160;

    /**
     * 位于原顶部条中、高度不超过该值的按钮被视为 TAB 按钮。
     */
    private static final int TAB_STRIP_MAX_Y = 64;
    private static final int TAB_MAX_HEIGHT = 22;
    /** 顶栏控件间距：搜索框到下拉框、下拉框到叉号完全一致。 */
    private static final int TOP_BAR_GAP = 6;
    private static final int CLOSE_BUTTON_SIZE = 18;

    /** Philia UI 自绘模组切换菜单：完全脱离原生 switcher 与 MasaGadget 快速切换框。 */
    private static final int MOD_SWITCHER_W = 150;
    private static final int MOD_SWITCHER_H = 18;
    private static final int MOD_SWITCHER_ROW_H = 18;
    private static final int MOD_SWITCHER_MAX_VISIBLE = 12;
    private static final int MOD_SWITCHER_SCROLLBAR_W = 8;

    /**
     * 渲染层控件在原版界面中的初始位置。
     */
    private static final int RENDER_LAYER_CONTROLS_X = 10;
    private static final int RENDER_LAYER_CONTROLS_Y = 60;

    /** 形状编辑器顶部控件（显示名称等）的原生起始 Y。 */
    private static final int SHAPE_EDITOR_TOP_Y = 20;
    /** 距屏幕底部小于该高度的控件属于底部锚定，不应套用顶部基准位移。 */
    private static final int BOTTOM_ANCHOR_MARGIN = 100;

    /**
     * 内容“凹槽”面板在受管控件边界外扩的像素数。
     */
    private static final int WELL_MARGIN = 6;

    private static final Map<Screen, ConfigScreenState> STATES = new WeakHashMap<>();

    /** 记录原本独立定位的输入框原始坐标（按对象身份保存，避免重复平移）。 */
    private static final Map<GuiTextFieldGeneric, int[]> STANDALONE_FIELD_ORIGINS = new WeakHashMap<>();
    private static final Map<Object, int[]> STANDALONE_CONTROL_ORIGINS = new WeakHashMap<>();

    /** 是否有滑块正在被拖动（拖动期间冻结布局重建，避免拖拽被中断）。 */
    private static boolean sliderDragging;

    /** 最近一次滑条渲染的时间戳（用于判断拖拽是否仍在进行）。 */
    private static long lastSliderRenderTime;

    /** 超过该时间没有滑条渲染，就认为拖拽已经结束（避免冻结卡死）。 */
    private static final long SLIDER_DRAG_TIMEOUT_MS = 200L;

    private ConfigScreenManager() {
    }

    public static void setSliderDragging(boolean dragging) {
        sliderDragging = dragging;

        if (dragging) {
            lastSliderRenderTime = System.currentTimeMillis();
        }
    }

    public static void markSliderRendering() {
        lastSliderRenderTime = System.currentTimeMillis();
    }

    public static boolean isSliderDragging() {
        if (sliderDragging && System.currentTimeMillis() - lastSliderRenderTime > SLIDER_DRAG_TIMEOUT_MS) {
            sliderDragging = false;
        }

        return sliderDragging;
    }

    /* ------------------------------------------------------------------ *
     *  布局主流程：每帧按屏幕状态按需重建并重排控件。
     * ------------------------------------------------------------------ */

    public static void ensureLayout(GuiBase screen) {
        if (isUnstyledPrinter(screen)) {
            // Hana beta30 打印机内部页面保持原生；侧栏入口仍要能跳到对应页面。
            applyPendingTabVanilla(screen);
            positionSwitcherVanilla(screen);
            restoreVanillaLayout(screen);
            return;
        }

        if (isManageDisabled(screen)) {
            return;
        }

        if (isSliderDragging() && STATES.containsKey(screen)) {
            return;
        }

        if (screen instanceof GuiConfigsBase configs) {
            ensureConfigsLayout(configs);
        } else if (screen instanceof GuiRenderLayerEditBase || isMiniHudShapeManager(screen)) {
            ensureRenderLayerLayout(screen);
        }
        // 閸忔湹绮悾宀勬桨閿涘牆顩?Litematica 濞撳弶鐓嬬仦鍌︾礆娣囨繃瀵?MaLiLib 閸樼喎顫愮敮鍐ㄧ湰閿?
    }

    /**
     * 客户端 tick：处理禁用重制 / 极小窗口时的原版恢复。
     *
     * <p>恢复需要重建界面（{@code initGui()}），必须在 tick 阶段执行而不是渲染阶段，
     * 否则界面可能停留在旧布局（与切换 TAB 的路径保持一致）。</p>
     *
     * <p>同时消费待恢复的滚动位置，避免重建后列表跳回顶部。</p>
     */
    public static void onClientTick() {
        Screen current = GuiUtils.getCurrentScreen();

        if (!(current instanceof GuiBase screen) || !STATES.containsKey(screen)) {
            return;
        }

        if (isManageDisabled(screen)) {
            restoreVanillaLayout(screen);
            return;
        }

        if (current instanceof GuiConfigsBase && ConfigEntryFilter.hasVisibilityChanged()) {
            refreshCurrentConfigScreen();
        }
    }

    /**
     * 重建当前配置界面（延迟到下一 tick，避免在点击 / 渲染流程中重建界面）。
     *
     * <p>重建前记录列表的滚动位置，重建后恢复，避免折叠 / 显示隐藏后列表跳回顶部。</p>
     */
    public static void refreshCurrentConfigScreen() {
        Screen current = GuiUtils.getCurrentScreen();

        if (!(current instanceof GuiBase screen)) {
            return;
        }

        Minecraft.getInstance().execute(() -> {
            int scrolled = getScrollValue(screen);
            screen.initGui();
            setScrollValue(screen, scrolled);
        });
    }

    private static int getScrollValue(GuiBase screen) {
        if (screen instanceof GuiListBase<?, ?, ?> list) {
            WidgetListBase<?, ?> widget = ((GuiListBaseAccessor) list).malilibui$getListWidget();

            if (widget != null) {
                return ((WidgetListBaseAccessor) widget).malilibui$getScrollBar().getValue();
            }
        }

        return 0;
    }

    private static void setScrollValue(GuiBase screen, int value) {
        if (screen instanceof GuiListBase<?, ?, ?> list) {
            WidgetListBase<?, ?> widget = ((GuiListBaseAccessor) list).malilibui$getListWidget();

            if (widget != null) {
                WidgetListBaseAccessor accessor = (WidgetListBaseAccessor) widget;
                GuiScrollBar bar = accessor.malilibui$getScrollBar();
                bar.setValue(Math.max(0, Math.min(value, bar.getMaxValue())));

                // initGui() 重建后 lastScrollbarPosition 已等于旧值，单改 scrollBar.value
                // 会让下一帧渲染误判“未变化”而不重建条目，画面仍停在顶部。
                // 这里强制清掉缓存并立即重建可见条目，使画面与滚动值一致。
                accessor.malilibui$setLastScrollbarPosition(-1);
                accessor.malilibui$reCreateListEntryWidgets();
            }
        }
    }

    private static int savedRebuildScroll;
    private static int pendingRebuildFrames;

    /** malilib 的数值“文本/滑块”切换按钮会重建界面，重建前记下滚动位置。 */
    public static void saveScrollBeforeRebuild() {
        Screen current = GuiUtils.getCurrentScreen();
        savedRebuildScroll = current instanceof GuiBase screen ? getScrollValue(screen) : 0;
        // 切换按钮触发 initGui()，随后 Philia UI 的 ensureList 在渲染前还会多次
        // reCreateListWidget（新建 scrollBar 归零）。用粘性窗口在若干帧内持续
        // 重新应用目标值，覆盖所有滞后重建；窗口结束后不再干预用户滚动。
        pendingRebuildFrames = 20;
    }

    /** ensureList() 每帧调用：返回本帧要恢复的滚动值并推进粘性窗口。 */
    public static int consumeRebuildScroll() {
        if (pendingRebuildFrames <= 0) {
            return -1;
        }
        pendingRebuildFrames--;
        return savedRebuildScroll;
    }

    public static boolean hasPendingRebuildScroll() {
        return pendingRebuildFrames > 0;
    }

    /**
     * 「启用界面重制」配置项的值变化回调（在按钮点击处理阶段同步调用）。
     *
     * <p>关闭时立即恢复原版布局并重建界面（与切换 TAB 相同的路径），
     * 这样不需要等下一帧 / 切页；重新开启时下一帧 ensure 会自动重新应用布局。</p>
     */
    public static void onRestyleEnabledChanged(boolean enabled) {
        Screen current = GuiUtils.getCurrentScreen();

        if (enabled || !(current instanceof GuiBase screen) || !STATES.containsKey(screen)) {
            return;
        }

        restoreVanillaLayout(screen);
    }

    /**
     * 返回某个界面当前生效的布局；未接管 / 已关闭重制时返回 null。
     *
     * <p>GuiListBase 的 mixin 用它来重定向列表控件的创建坐标，
     * 这样我们不需要修改原版的列表坐标字段。</p>
     */
    public static ConfigLayout layoutFor(GuiBase screen) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || state.layout == null) {
            return null;
        }

        return state.layout;
    }

    /** 排除 Hana beta29 及以后的打印机（新 UI）；旧版 Hana、dev446、bunnyi 等继续适配。 */
    private static boolean isUnstyledPrinter(GuiBase screen) {
        if (!(screen instanceof GuiConfigsBase configs) || !isHanaPrinterInstalled()) {
            return false;
        }

        // r1 外层包装模组可能让 getModId() 返回非预期值；类名兜底，避免误接管。
        return isHanaPrinterModId(configs.getModId())
                || screen.getClass().getName().startsWith("me.aleksilassila.litematica.printer.gui");
    }

    /** 外层包装 id 与子模组 id 都算 Hana 打印机。 */
    private static boolean isHanaPrinterModId(String modId) {
        return HANA_PRINTER_MOD_ID.equals(modId) || HANA_PRINTER_WRAPPER_MOD_ID.equals(modId);
    }

    /** 当前屏幕是否为需要完全放手的 Hana 新 UI 打印机页面。 */
    public static boolean isHanaPrinterScreenActive() {
        Screen current = GuiUtils.getCurrentScreen();
        return current instanceof GuiBase gui && isUnstyledPrinter(gui);
    }

    /**
     * 判断装的是否为需要排除的 Hana 新 UI 打印机，三条版本线：
     * beta+数字 >= 29、dev+数字 > 446、或 -hana-r+数字（r1/r2…）。
     * beta29/30/31…、dev447+、r1+ 命中；旧 Hana(beta25…)、dev446 及更早、
     * bunnyi(1.2.4-bunnyi116) 不会。结果缓存，因为游戏进程内 mod 版本不变。
     */
    public static boolean isHanaPrinterInstalled() {
        if (hanaPrinterDetected == null) {
            hanaPrinterDetected = FabricLoader.getInstance().getAllMods().stream()
                    .filter(container -> isHanaPrinterModId(container.getMetadata().getId()))
                    .map(container -> isNewUiHanaVersion(
                            container.getMetadata().getVersion().getFriendlyString()))
                    .reduce(false, (a, b) -> a || b);
        }

        return hanaPrinterDetected;
    }

    /**
     * 取标记（beta/dev）后紧跟的数字，没有则返回 -1。
     * 版本号统一小写，bunnyi 的 "bunnyi116" 不含 beta/dev 标记，不会被误判。
     */
    private static int versionNumberAfter(String version, String marker) {
        int at = version.indexOf(marker);

        if (at < 0) {
            return -1;
        }

        int start = at + marker.length();
        int end = start;

        while (end < version.length() && Character.isDigit(version.charAt(end))) {
            end++;
        }

        if (end == start) {
            return -1;
        }

        try {
            return Integer.parseInt(version.substring(start, end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** beta 数字 >= 29、dev 数字 > 446、或带 -hana-r+数字，即为需要排除的新 UI。 */
    private static boolean isNewUiHanaVersion(String version) {
        if (version == null) {
            return false;
        }

        String lower = version.toLowerCase(Locale.ROOT);

        return versionNumberAfter(lower, HANA_BETA_MARKER) >= HANA_BETA_MIN
                || versionNumberAfter(lower, HANA_DEV_MARKER) > HANA_DEV_LAST
                || versionNumberAfter(lower, HANA_R_MARKER) >= 0;
    }

    public static boolean isUnstyledPrinterScreen(GuiBase screen) {
        return isUnstyledPrinter(screen);
    }

    /**
     * 未接管的打印机页面：只把右上角模组切换框放到适配界面里的同一坐标。
     * Hana 在切换内置页面时会重设控件坐标，因此渲染前也会再调用一次。
     */
    public static void positionSwitcherVanilla(GuiBase screen) {
        if (!(screen instanceof GuiConfigsBase configs)) {
            return;
        }

        WidgetDropDownList<ModInfo> switcher =
                ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget();

        if (switcher == null) {
            return;
        }

        int tabCount = 0;

        for (ButtonBase button : ((GuiBaseAccessor) screen).malilibui$getButtons()) {
            if (isTabButton(button) && !isMiniHudActionButton(button)) {
                tabCount++;
            }
        }

        ConfigLayout layout = ConfigLayout.compute(screen.getScreenWidth(), screen.getScreenHeight(), tabCount);
        int y = layout.panelY + 4;
        int closeX = layout.contentX + layout.contentW - CLOSE_BUTTON_SIZE;
        int switchW = switcher.getWidth() > 0 ? switcher.getWidth() : 130;
        int switchX = Math.max(layout.contentX + 8, closeX - TOP_BAR_GAP - switchW);

        if (switcher.getX() != switchX || switcher.getY() != y) {
            switcher.setPosition(switchX, y);
        }
    }

    /** 未被接管的界面仍要响应左侧模组树里“工作台 / 更多打印设置”的跳转。 */
    private static void applyPendingTabVanilla(GuiBase screen) {
        Integer pending = PENDING_TAB.remove(screen);

        if (pending == null || pending < 0) {
            return;
        }

        List<ButtonBase> tabs = new ArrayList<>();

        for (ButtonBase button : ((GuiBaseAccessor) screen).malilibui$getButtons()) {
            if (isTabButton(button) && !isMiniHudActionButton(button)) {
                tabs.add(button);
            }
        }

        if (pending >= tabs.size()) {
            return;
        }

        ButtonBase button = tabs.get(pending);
        IButtonActionListener listener = ((ButtonBaseAccessor) button).malilibui$getActionListener();

        if (listener == null) {
            return;
        }

        Minecraft.getInstance().execute(() -> {
            if (GuiUtils.getCurrentScreen() == screen) {
                listener.actionPerformedWithButton(button, 0);
            }
        });
    }

    private static boolean isManageDisabled(GuiBase screen) {
        if (!UiConfigs.General.ENABLED.getBooleanValue()) {
            return true;
        }

        if (isUnstyledPrinter(screen)) {
            return true;
        }

        return screen.getScreenWidth() < MIN_SCREEN_W || screen.getScreenHeight() < MIN_SCREEN_H;
    }

    private static ConfigScreenState stateFor(GuiBase screen) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null) {
            state = new ConfigScreenState(screen);
            STATES.put(screen, state);
        }

        return state;
    }

    private static boolean isTooSmallToManage(GuiBase screen) {
        if (screen.getScreenWidth() < MIN_SCREEN_W || screen.getScreenHeight() < MIN_SCREEN_H) {
            restoreVanillaLayout(screen);
            return true;
        }

        return false;
    }

    private static boolean isDisabledByConfig(GuiBase screen) {
        if (UiConfigs.General.ENABLED.getBooleanValue()) {
            return false;
        }

        restoreVanillaLayout(screen);
        return true;
    }

    /**
     * 恢复原版布局（幂等）：还原被我们修改过的列表宿主坐标，
     * 并在需要时重建一次界面，让子类按原版位置重建 TAB 按钮与列表控件。
     *
     * <p>保留接管状态而不是直接丢弃，以便重新启用重制时能立刻重新应用布局。</p>
     */
    private static void restoreVanillaLayout(GuiBase screen) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null) {
            return;
        }

        boolean needsRebuild = state.ready || state.layout != null;

        state.ready = false;
        state.layout = null;

        if (needsRebuild) {
            MalilibUiMod.LOGGER.info("[{}] Restoring vanilla layout for {}",
                    MalilibUiMod.MOD_NAME, screen.getClass().getSimpleName());

            if (screen instanceof GuiListBase<?, ?, ?>) {
                ((GuiListBaseAccessor) screen).malilibui$setListWidgetField(null);
            }

            screen.initGui();
        }
    }

    private static void ensureConfigsLayout(GuiConfigsBase configs) {
        if (isDisabledByConfig(configs) || isTooSmallToManage(configs)) {
            return;
        }

        ConfigScreenState state = stateFor(configs);
        applyNavLayout(configs, state);

        if (true) {
            for (ButtonBase nav : state.navButtons) {
                nav.setPosition(-1000, -1000);
            }
        }

        ensureSearchField(configs, state);
        ensureModTree(configs, state);
        ensureList(configs, state);
        ensureModSwitcher(configs, state);
        positionExtraDropdowns(configs, state);
        state.ready = true;
    }

    private static final java.util.Set<String> EXPANDED_MODS = new java.util.LinkedHashSet<>();
    private static boolean treeBarDragging;
    /** 鐠恒劎鏅棃顫箽閻ｆ瑦鐖查惃鍕泊閸斻劋缍呯純顕嗙礉閸掑洦宕插Ο锛勭矋閺冩湹绗夐崶鐐恒€婇妴?*/
    private static int TREE_SCROLL;
    private static boolean PRESERVE_TREE_SCROLL;
    private static String SUPPRESS_AUTO_SCROLL_MOD;
    /** 上次“自动滚动到当前 mod”的 modId（跨界面共享）。进入同 mod 的子界面（形状/渲染层
     *  编辑页）或 mod 内 tab 切换时不重置，从而避免重复置顶；只有真正切换 mod 才触发。 */
    private static String AUTO_SCROLL_MOD_ID;

    public static int getSavedTreeScroll() {
        return TREE_SCROLL;
    }

    /** GUI 被关闭（setScreen(null)）时重置，让下次通过快捷键/ModMenu 重新打开时
     *  恢复“自动滚动到当前 mod”的置顶行为。 */
    public static void onScreenClosed() {
        AUTO_SCROLL_MOD_ID = null;
    }

    private static void setTreeScroll(ConfigScreenState state, int value) {
        state.treeScroll = Math.max(0, value);
        TREE_SCROLL = state.treeScroll;
    }

    /**
     * 确保配置搜索栏存在（2.0 后切换 TAB 会重建搜索框），并把它放回内容区顶部。
     */
    private static void ensureSearchField(GuiBase screen, ConfigScreenState state) {
        

        ConfigLayout layout = state.layout;
        int x = layout.sidebarX + layout.sidebarW + 17;
        int y = layout.panelY + 4;

        // 顶栏从右到左：叉号 -> Philia UI 自绘切换菜单 -> 搜索框。
        // 原生 switcher 与 MasaGadget 快速切换框已被屏蔽，不再占用顶栏空间。
        int right = modSwitcherBounds(state)[0] - TOP_BAR_GAP;
        int w = Math.max(80, right - x);

        if (state.searchField == null) {
            GuiTextFieldGeneric field = new GuiTextFieldGeneric(x, y, w, 18, screen.getFont());
            field.setMaxLength(64);
            field.setFocused(false);
            state.searchActive = false;
            state.searchField = field;
            ((GuiBaseAccessor) screen).malilibui$getTextFields().add(new TextFieldWrapper<>(field, null));
        } else {
            state.searchField.setX(x);
            state.searchField.setY(y);
            state.searchField.setWidth(w);
            state.searchField.setHeight(18);
        }

        if (screen instanceof fi.dy.masa.malilib.gui.GuiListBase<?, ?, ?> listBase) {
            fi.dy.masa.malilib.gui.widgets.WidgetListBase<?, ?> listWidget =
                    ((com.github.bunnyi116.malilibui.mixin.accessor.GuiListBaseAccessor) listBase)
                            .malilibui$getListWidget();

            if (listWidget != null && listWidget.getSearchBarWidget() != null) {
                // 閸掓銆冮崘鍛畱閹兼粎鍌ㄥ鍡楀嚒鐞氼偊銆婇弽蹇撳絿娴狅綇绱濈粔璇插毉鐏炲繐绠烽柆鍨帳闁插秴顦查妴?
                fi.dy.masa.malilib.gui.widgets.WidgetSearchBar bar = listWidget.getSearchBarWidget();
                GuiTextFieldGeneric nativeBox =
                        ((com.github.bunnyi116.malilibui.mixin.accessor.WidgetSearchBarAccessor) bar)
                                .malilibui$getSearchBox();
                state.nativeSearchBox = nativeBox;
                bar.setSearchOpen(true);
                nativeBox.setFocused(false);

                boolean changed = !state.searchField.getValue().equals(nativeBox.getValue());
                nativeBox.setValue(state.searchField.getValue());

                if (changed) {
                    state.lastNativeSearch = state.searchField.getValue();
                    ((com.github.bunnyi116.malilibui.mixin.accessor.WidgetListBaseAccessor) listWidget)
                            .malilibui$refreshBrowserEntries();
                }
            }
        }

        String text = state.searchField.getValue();

        if (!text.equals(state.searchQuery)) {
            state.searchQuery = text;
        }
    }

    private static void ensureModTree(GuiBase screen, ConfigScreenState state) {
        

        ConfigLayout layout = state.layout;
        state.treeRows.clear();

        String currentModId = getModId(screen);

        if (SUPPRESS_AUTO_SCROLL_MOD != null && SUPPRESS_AUTO_SCROLL_MOD.equals(currentModId)) {
            setTreeScroll(state, TREE_SCROLL);
            AUTO_SCROLL_MOD_ID = currentModId;
            SUPPRESS_AUTO_SCROLL_MOD = null;
        } else if (PRESERVE_TREE_SCROLL) {
            setTreeScroll(state, TREE_SCROLL);
            // 记住当前 mod，避免随后的 auto-scroll 判定把刚恢复的滚动又覆盖成置顶
            // （否则 mod 内点侧栏 tab 进入子界面会触发侧栏置顶）。
            AUTO_SCROLL_MOD_ID = currentModId;
            PRESERVE_TREE_SCROLL = false;
        } else if (currentModId.equals(AUTO_SCROLL_MOD_ID)) {
            // 同 mod 的子界面（如点形状“配置”进入编辑页）：新界面实例的 treeScroll
            // 初始为 0，若不恢复会跳到侧栏顶部；这里恢复全局滚动位置保持不动。
            setTreeScroll(state, TREE_SCROLL);
        }

        if (!state.autoExpanded) {
            EXPANDED_MODS.add(currentModId);
            state.autoExpanded = true;
        }

        final int modRowH = 24;
        final int tabRowH = 14;
        int bottom = layout.listY + layout.listH + 6;
        java.util.List<ModTree.ModEntry> entries = ModTree.snapshot();

        int totalH = 0;

        for (ModTree.ModEntry entry : entries) {
            totalH += modRowH + 6;

            if (EXPANDED_MODS.contains(entry.info().modId())) {
                totalH += entry.tabs().size() * tabRowH;
            }
        }

        int viewH = bottom - layout.navY;
        int maxScroll = Math.max(0, totalH - viewH);

        if (!currentModId.equals(AUTO_SCROLL_MOD_ID)) {
            int acc = 0;
            int targetTop = 0;
            for (ModTree.ModEntry entry : entries) {
                if (entry.info().modId().equals(currentModId)) {
                    targetTop = acc;
                    break;
                }
                acc += modRowH + 6;
                if (EXPANDED_MODS.contains(entry.info().modId())) {
                    acc += entry.tabs().size() * tabRowH;
                }
            }
            setTreeScroll(state, Math.min(targetTop, maxScroll));
            // Wait for the full tree before marking auto-scroll as handled.
            if (maxScroll > 0 || targetTop == 0) {
                AUTO_SCROLL_MOD_ID = currentModId;
            }
        }

        state.treeScroll = Math.max(0, Math.min(state.treeScroll, maxScroll));
        state.treeContentH = totalH;

        int y = layout.navY - state.treeScroll;

        for (ModTree.ModEntry entry : entries) {
            if (y >= bottom) {
                break;
            }

            String modId = entry.info().modId();
            boolean current = modId.equals(currentModId);
            boolean expanded = EXPANDED_MODS.contains(modId);
            String name = UiTheme.trim(screen.getFont(), entry.info().modName(), layout.navW - 30);
            String version = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(modId)
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");

            state.treeRows.add(new ConfigScreenState.TreeRow(layout.navX, y, layout.navW, modRowH,
                    name, version, current, false, modId, -1));
            y += modRowH;

            if (expanded) {
                java.util.List<String> tabs = entry.tabs();

                if (current && !state.navButtons.isEmpty()) {
                    tabs = new java.util.ArrayList<>();

                    for (ButtonBase nav : state.navButtons) {
                        tabs.add(((ButtonBaseAccessor) nav).malilibui$getDisplayString());
                    }
                }

                for (int tabIndex = 0; tabIndex < tabs.size(); tabIndex++) {
                    if (y >= bottom) {
                        break;
                    }

                    String tabName = UiTheme.trim(screen.getFont(), tabs.get(tabIndex), layout.navW - 42);
                    state.treeRows.add(new ConfigScreenState.TreeRow(layout.navX + 8, y,
                            layout.navW - 8, tabRowH, tabName, "",
                            current && tabIndex == state.selectedTabIndex, true, modId, tabIndex));
                    y += tabRowH;
                }
            }

            y += 6;
        }

        for (ButtonBase nav : state.navButtons) {
            nav.setPosition(-1000, -1000);
        }
    }

    /**
     * 跨模组跳转前的通用预处理：部分模组（如 MiniHUD）把当前页签存在静态枚举字段
     * 里，并在 {@code initGui()} 开头据此决定是否重定向到子界面（形状页）。
     * 若静态值停留在子界面，新界面一打开就被再次重定向回去，表现就是“回到该模组
     * 永远停在形状页”，极端情况下还会因连续重定向而出现空白界面。
     *
     * <p>这里按通用约定处理：查找目标界面类（含父类）上名为 {@code tab} 的静态枚举
     * 字段，用目标模组记住的页签序号预置它。找不到字段的模组不受影响。</p>
     */
    private static void prepareTargetGui(GuiBase target, int requestedTab) {
        String modId = getModId(target);

        if (modId == null) {
            return;
        }

        // 模组行本身不带页签序号（传 -1），取该模组上次记住的页签；
        // tab 行传入的就是真实序号。
        Integer remembered = LAST_TAB.get(modId);
        int index = requestedTab >= 0 ? requestedTab
                : (remembered != null ? remembered : 0);

        try {
            java.lang.reflect.Field tabField = findTabField(target.getClass());

            if (tabField == null) {
                return;
            }

            Object[] constants = tabField.getType().getEnumConstants();

            if (constants == null || index >= constants.length) {
                return;
            }

            tabField.setAccessible(true);
            tabField.set(null, constants[index]);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 定位“当前页签”所在的静态枚举字段。不同 masa 系模组存储位置不同：
     * MiniHUD 存在 GuiConfigs.tab，Litematica 存在 DataManager.configGuiTab。
     * 用两条通用规则避免硬编码具体模组：先找目标类（含父类）上名字含 "tab"
     * 的静态枚举字段；找不到再找同包 data.DataManager（或包根 DataManager）
     * 上的同类字段。
     */
    private static java.lang.reflect.Field findTabField(Class<?> guiClass) {
        for (Class<?> c = guiClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (isTabEnumField(field)) {
                    return field;
                }
            }
        }

        String pkg = guiClass.getPackageName();
        int dot = pkg.lastIndexOf('.');

        if (dot <= 0) {
            return null;
        }

        String parent = pkg.substring(0, dot);
        ClassLoader loader = guiClass.getClassLoader();

        for (String candidate : new String[] { parent + ".data.DataManager", parent + ".DataManager" }) {
            try {
                Class<?> dm = Class.forName(candidate, false, loader);

                for (java.lang.reflect.Field field : dm.getDeclaredFields()) {
                    if (isTabEnumField(field)) {
                        return field;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        return null;
    }

    private static boolean isTabEnumField(java.lang.reflect.Field field) {
        return java.lang.reflect.Modifier.isStatic(field.getModifiers())
                && field.getType().isEnum()
                && field.getName().toLowerCase().contains("tab");
    }

    /** Handles clicks on the custom tree without ButtonGeneric list churn. */
    public static void onNativeTabClick(GuiBase screen, double mouseX, double mouseY) {
        if (screen instanceof GuiConfigsBase) {
            return;
        }

        List<ButtonBase> buttons = ((GuiBaseAccessor) screen).malilibui$getButtons();
        int tabIndex = 0;

        for (ButtonBase button : buttons) {
            if (!isTabButton(button)) {
                continue;
            }

            if (button.isMouseOver((int) mouseX, (int) mouseY)) {
                LAST_TAB.put(ACTIVE_MOD_ID, tabIndex);
                if (ACTIVE_CONFIG_SCREEN != null) {
                    stateFor(ACTIVE_CONFIG_SCREEN).selectedTabIndex = tabIndex;
                }
                return;
            }

            tabIndex++;
        }
    }
    public static boolean onTreeClick(GuiBase screen, double mouseX, double mouseY, int mouseButton) {
        if (!hasLayout(screen)) {
            return false;
        }

        ConfigScreenState state = stateFor(screen);
        ConfigLayout layout = state.layout;

        if (mouseX < layout.sidebarX || mouseX > layout.sidebarX + layout.sidebarW ||
                mouseY < layout.navY || mouseY > layout.sidebarY + layout.sidebarH) {
            return false;
        }

        String currentModId = getModId(screen);

        for (ConfigScreenState.TreeRow row : state.treeRows) {
            if (!row.contains(mouseX, mouseY)) {
                continue;
            }

            if (row.tab()) {
                if (row.modId().equals(currentModId) && row.tabIndex() < state.navButtons.size()) {
                    PRESERVE_TREE_SCROLL = true;
                    int previousTab = state.selectedTabIndex;
                    state.selectedTabIndex = row.tabIndex();
                    ButtonBase nativeButton = state.navButtons.get(row.tabIndex());
                    var listener = ((ButtonBaseAccessor) nativeButton).malilibui$getActionListener();

                    if (listener != null) {
                        listener.actionPerformedWithButton(nativeButton, 0);
                    }

                    Screen afterClick = GuiUtils.getCurrentScreen();
                    // 跳到本模组的子界面（如 MiniHUD 形状页、Litematica 渲染层页）属于正常的
                    // tab 切换，应保留目标 tab 高亮；只有跳到别的模组 / 界面关闭才算“切换未生效”。
                    boolean sameModSubScreen = afterClick instanceof GuiBase guiAfter
                            && getModId(guiAfter).equals(currentModId);

                    if (screen instanceof GuiConfigsBase && afterClick != screen
                            && !(afterClick instanceof GuiConfigsBase) && !sameModSubScreen) {
                        state.selectedTabIndex = previousTab;
                        LAST_TAB.put(currentModId, previousTab);
                    } else {
                        LAST_TAB.put(currentModId, row.tabIndex());
                    }
                } else {
                    ModTree.ModEntry entry = ModTree.snapshot().stream()
                            .filter(e -> e.info().modId().equals(row.modId())).findFirst().orElse(null);

                    if (entry != null) {
                        GuiBase target = entry.info().configScreenSupplier().get();

                        if (target != null) {
                            SUPPRESS_AUTO_SCROLL_MOD = row.modId();
                            // 跨模组跳转前先记下目标 tab，供重定向后的子界面（如形状列表页）
                            // 从 LAST_TAB 恢复侧栏高亮；否则会沿用上一次所在的旧 tab。
                            LAST_TAB.put(row.modId(), row.tabIndex());
                            prepareTargetGui(target, row.tabIndex());
                            PENDING_TAB.put(target, row.tabIndex());
                            GuiBase.openGui(target);
                        }
                    }
                }

                return true;
            }

            if (row.modId().equals(currentModId)) {
                if (!EXPANDED_MODS.remove(row.modId())) {
                    EXPANDED_MODS.add(row.modId());
                }
            } else {
                EXPANDED_MODS.add(row.modId());
                ModTree.ModEntry entry = ModTree.snapshot().stream()
                        .filter(e -> e.info().modId().equals(row.modId())).findFirst().orElse(null);

                if (entry != null) {
                    GuiBase target = entry.info().configScreenSupplier().get();

                    if (target != null) {
                        SUPPRESS_AUTO_SCROLL_MOD = row.modId();
                        prepareTargetGui(target, -1);
                        GuiBase.openGui(target);
                    }
                }
            }

            return true;
        }

        return true;
    }
    /** MasaGadget 的快速切换框属于顶栏，取到它以便从“下移”的排序/筛选框中排除。 */
    private static WidgetDropDownList<?> getMasaGadgetSwitcher(GuiConfigsBase configs) {
        try {
            java.lang.reflect.Field field = findField(configs.getClass(), "masa_gadget$masaModGuiList");

            if (field != null) {
                field.setAccessible(true);
                Object value = field.get(configs);

                if (value instanceof WidgetDropDownList<?> dropdown) {
                    return dropdown;
                }
            }
        } catch (Throwable ignored) {
        }

        return null;
    }

    private static java.lang.reflect.Field findField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    /**
     * 读取 MagicLib/TweakMore 配置界面里单独渲染的 hoveringWidgets。
     * 这里刻意用反射，不能直接 instanceof 任何 Mixin 类：
     * Mixin 禁止外部代码直接加载 Mixin 类，否则打开部分模组（如 MiniHUD）
     * 的配置界面时会抛 IllegalClassLoadError 崩溃。
     */
    private static List<WidgetBase> getHoveringWidgets(GuiConfigsBase configs) {
        try {
            java.lang.reflect.Field field = findField(configs.getClass(), "hoveringWidgets");

            if (field != null) {
                field.setAccessible(true);
                Object value = field.get(configs);

                if (value instanceof List<?> list) {
                    List<WidgetBase> result = new ArrayList<>();

                    for (Object item : list) {
                        if (item instanceof WidgetBase widget) {
                            result.add(widget);
                        }
                    }

                    return result;
                }
            }
        } catch (Throwable ignored) {
            // 没有该字段的模组界面直接忽略。
        }

        return java.util.Collections.emptyList();
    }

    private static void positionExtraDropdowns(GuiConfigsBase configs, ConfigScreenState state) {
        

        ConfigLayout layout = state.layout;
        WidgetDropDownList<ModInfo> switcher = ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget();
        WidgetDropDownList<?> masaSwitcher = getMasaGadgetSwitcher(configs);
        List<WidgetDropDownList<?>> extras = new ArrayList<>();

        for (WidgetBase widget : ((GuiBaseAccessor) configs).malilibui$getWidgets()) {
            if (widget instanceof WidgetDropDownList<?> dropdown
                    && dropdown != switcher && dropdown != masaSwitcher && !extras.contains(dropdown)) {
                extras.add(dropdown);
            }
        }

        // MagicLib/TweakMore 的筛选/排序框在 hoveringWidgets 里单独渲染，可能不在 widgets 列表，
        // 一并纳入统一定位，避免“无”和“最近使用”上下错位重叠。
        // 注意：不能用 instanceof 直接引用 Mixin 类，运行时 Mixin 禁止外部直接加载，
        // 否则在部分模组（如 MiniHUD）的配置界面会崩溃；这里改用反射读字段。
        for (WidgetBase widget : getHoveringWidgets(configs)) {
            if (widget instanceof WidgetDropDownList<?> dropdown
                    && dropdown != switcher && dropdown != masaSwitcher && !extras.contains(dropdown)) {
                extras.add(dropdown);
            }
        }

        if (extras.isEmpty()) {
            return;
        }

        // 原生 switcher 已被屏蔽并移到屏幕外，改用自绘切换菜单左边界作为其它
        // 下拉框（各 mod 的字母顺序筛选等）的排布基准，保持它们仍在顶栏正常位置。
        int[] switchBounds = modSwitcherBounds(state);
        int right = switchBounds[0] - TOP_BAR_GAP;
        int y = switchBounds[1];

        // MagicLib/MasaGadget 的排序、筛选下拉框（如“最近使用”“字母顺序”）
        // 排在内容区顶部那一行、彼此相邻，不再堆在顶栏模组切换器旁边。
        // 右边界必须给工作区列表的竖直滚动条留出空间，否则会盖在滚动条上无法拖动。
        int scrollbarReserve = 26;
        int contentRight = layout.contentX + layout.contentW - scrollbarReserve;
        int contentRowY = layout.panelY + 32;
        int extraGap = 6;
        int leftmostExtraX = Integer.MAX_VALUE;

        for (int i = extras.size() - 1; i >= 0; --i) {
            WidgetDropDownList<?> dropdown = extras.get(i);

            String dropdownClass = dropdown.getClass().getName();
            if (dropdownClass.contains("magiclib") || dropdownClass.contains("SelectorDropDownList")) {
                int width = dropdown.getWidth() > 0 ? dropdown.getWidth() : 130;
                int dropdownH = dropdown.getHeight() > 0 ? dropdown.getHeight() : 18;
                contentRight -= width;
                dropdown.setWidth(width);
                dropdown.setHeight(dropdownH);
                dropdown.setPosition(Math.max(layout.contentX + 8, contentRight), contentRowY);
                leftmostExtraX = Math.min(leftmostExtraX, dropdown.getX());
                contentRight -= extraGap;
                expandMasaGadgetVisibleEntries();
                continue;
            }

            int width = dropdown.getWidth();
            right -= width;
            dropdown.setPosition(Math.max(layout.contentX + 8, right), y);
            right -= 4;
        }

        // TweakMore/MagicLib 的“快捷键搜索”按钮由原生搜索栏绘制，位置固定在内容区右侧，
        // 会被上面重新排布的筛选/排序下拉框盖住。保持它原本的原生外观与功能，只挪到这一行左侧。
        positionSearchKeybindButton(configs, state, leftmostExtraX, contentRowY, 16);
    }

    /**
     * 把 malilib 搜索栏自带的快捷键搜索按钮移到筛选/排序下拉框左边。
     *
     * <p>该按钮由 {@code WidgetSearchBarConfigs} 自己绘制（不在 GuiBase.buttons 中），
     * TweakMore 等模组把它放在内容区右侧，正好和 Philia UI 重新定位后的下拉框重叠。
     * 这里只改坐标，不改按钮实例、宽高或监听器，因此点击/热键搜索功能完全不变，
     * 外观也保持原生（“无框”）样式。</p>
     */
    private static void positionSearchKeybindButton(GuiConfigsBase configs, ConfigScreenState state,
                                                    int leftmostExtraX, int rowY, int rowH) {
        if (leftmostExtraX == Integer.MAX_VALUE) {
            return;
        }

        try {
            WidgetListBase<?, ?> listWidget = ((GuiListBaseAccessor) configs).malilibui$getListWidget();

            if (listWidget == null || listWidget.getSearchBarWidget() == null) {
                return;
            }

            WidgetSearchBar bar = listWidget.getSearchBarWidget();
            java.lang.reflect.Field field = findField(bar.getClass(), "button");

            if (field == null) {
                for (Class<?> c = bar.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        if (ButtonBase.class.isAssignableFrom(f.getType())) {
                            field = f;
                            break;
                        }
                    }

                    if (field != null) {
                        break;
                    }
                }
            }

            if (field == null) {
                return;
            }

            field.setAccessible(true);
            Object value = field.get(bar);

            if (!(value instanceof ButtonBase button)) {
                return;
            }

            int x = Math.max(state.layout.contentX + 8, leftmostExtraX - 6 - button.getWidth());
            int y = rowY + (rowH - button.getHeight()) / 2;

            if (button.getX() != x || button.getY() != y) {
                button.setPosition(x, y);
            }
        } catch (Throwable ignored) {
            // 某些版本的 malilib 字段名不同；找不到时保持原生布局即可。
        }
    }

    private static boolean masaGadgetEntriesExpanded;

    private static void expandMasaGadgetVisibleEntries() {
        if (masaGadgetEntriesExpanded) {
            return;
        }

        try {
            Class<?> configs = Class.forName("com.plusls.MasaGadget.game.Configs");
            Object option = configs.getField("fastSwitchMasaGadgetConfigGuiVisibleEntries").get(null);
            Object value = option.getClass().getMethod("getIntegerValue").invoke(option);

            if (value instanceof Integer current && current < 12) {
                try {
                    option.getClass().getMethod("setIntegerValue", int.class).invoke(option, 12);
                } catch (NoSuchMethodException e) {
                    option.getClass().getMethod("setValue", Object.class).invoke(option, 12);
                }
            }

            masaGadgetEntriesExpanded = true;
        } catch (Throwable ignored) {
        }
    }

    private static boolean isMiniHudActionButton(ButtonBase button) {
        if (button == null) {
            return false;
        }
        String label = ((ButtonBaseAccessor) button).malilibui$getDisplayString();
        return label.contains("导入") || label.contains("添加形状")
                || label.equalsIgnoreCase("Import") || label.toLowerCase().contains("add shape");
    }

    public static boolean isMiniHudShapeManager(GuiBase screen) {
        return screen.getClass().getName().equals("fi.dy.masa.minihud.gui.GuiShapeManager");
    }

    /** 形状编辑器页面（由形状列表点“配置”进入），与形状列表页是不同的界面类。 */
    public static boolean isMiniHudShapeEditor(GuiBase screen) {
        return screen.getClass().getName().equals("fi.dy.masa.minihud.gui.GuiShapeEditor");
    }

    private static void ensureRenderLayerLayout(GuiBase screen) {
        if (isMiniHudShapeManager(screen)) {
            GuiBaseAccessor shellAccess = (GuiBaseAccessor) screen;
            if (shellAccess.malilibui$getButtons().isEmpty() && shellAccess.malilibui$getWidgets().isEmpty()) {
                return;
            }
        }

        if (isDisabledByConfig(screen) || isTooSmallToManage(screen)) {
            return;
        }

        ConfigScreenState state = stateFor(screen);
        applyNavLayout(screen, state);

        for (ButtonBase button : state.navButtons) {
            ((ButtonBaseAccessor) button).malilibui$setVisible(false);
        }

        ensureModTree(screen, state);
        if (isMiniHudShapeManager(screen)) {
            ensureShapeManagerLayout(screen, state);
            return;
        }

        positionStandaloneControls(screen, state);
        state.ready = true;
    }

    private static void applyNavLayout(GuiBase screen, ConfigScreenState state) {
        List<ButtonBase> buttons = ((GuiBaseAccessor) screen).malilibui$getButtons();

        if (!state.navButtons.isEmpty()) {
            for (ButtonBase button : state.navButtons) {
                if (!buttons.contains(button)) {
                    state.navButtons.clear();
                    break;
                }
            }
        }

        if (state.navButtons.isEmpty()) {
            for (ButtonBase button : buttons) {
                if (isTabButton(button) && !isMiniHudActionButton(button)) {
                    state.navButtons.add(button);
                }
            }
        }

        // 形状编辑器（GuiShapeEditor）没有原生 tab 按钮，navButtons 为空会令
        // hasSidebar=false、左侧导航栏消失。为这类“无 tab 但属于已知模组”的子页面
        // 强制保留侧栏（侧栏里的 tab 行改用缓存的标签，只作导航/高亮用）。
        int tabCount = state.navButtons.size();

        if (tabCount == 0 && isMiniHudShapeEditor(screen)) {
            tabCount = 1;
        }

        ConfigLayout layout = ConfigLayout.compute(screen.getScreenWidth(), screen.getScreenHeight(),
                tabCount);
        state.layout = layout;

        List<String> tabLabels = new ArrayList<>();

        for (ButtonBase button : state.navButtons) {
            tabLabels.add(((ButtonBaseAccessor) button).malilibui$getDisplayString());
        }

        ModTree.cacheTabs(getModId(screen), tabLabels);

        if (screen instanceof GuiConfigsBase) {
            ACTIVE_MOD_ID = getModId(screen);
            ACTIVE_CONFIG_SCREEN = screen;
        }

        for (int i = 0; i < state.navButtons.size(); i++) {
            final int tabIndex = i;
            ButtonBase button = state.navButtons.get(i);
            if (TAB_WRAPPED.put(button, Boolean.TRUE) == null) {
                IButtonActionListener original = ((ButtonBaseAccessor) button).malilibui$getActionListener();
//#if MC>=260400
//$$                // MaLiLib 0.31.0 的 IButtonActionListener 继承 IButtonActionHandler，
//$$                // handleAction 需返回 boolean（是否消费事件）。
//$$                button.setActionListener((clicked, mouseButton) -> {
//$$                    String modId = ACTIVE_MOD_ID != null ? ACTIVE_MOD_ID : getModId(screen);
//$$                    LAST_TAB.put(modId, tabIndex);
//$$                    if (ACTIVE_CONFIG_SCREEN != null) {
//$$                        stateFor(ACTIVE_CONFIG_SCREEN).selectedTabIndex = tabIndex;
//$$                    }
//$$                    if (original != null) {
//$$                        original.actionPerformedWithButton(clicked, mouseButton);
//$$                    }
//$$                    return true;
//$$                });
//#else
                button.setActionListener((clicked, mouseButton) -> {
                    String modId = ACTIVE_MOD_ID != null ? ACTIVE_MOD_ID : getModId(screen);
                    LAST_TAB.put(modId, tabIndex);
                    if (ACTIVE_CONFIG_SCREEN != null) {
                        stateFor(ACTIVE_CONFIG_SCREEN).selectedTabIndex = tabIndex;
                    }
                    if (original != null) {
                        original.actionPerformedWithButton(clicked, mouseButton);
                    }
                });
//#endif
            }
            int x = layout.navX;
            int y = layout.navItemY(i);

            if (button.getX() != x || button.getY() != y ||
                    button.getWidth() != layout.navW || button.getHeight() != layout.navItemH) {
                button.setPosition(x, y);
                button.setWidth(layout.navW);
                button.setHeight(layout.navItemH);
            }
        }

        if (!TAB_RESTORED.contains(screen)) {
            String rememberedModId = getModId(screen);
            Integer rememberedTab = LAST_TAB.get(rememberedModId);

            // 有原生 tab 按钮的页面按范围校验；无 tab 按钮的子页面（形状编辑器）
            // 直接用记忆值，让侧栏高亮停留在正确的 tab。
            if (rememberedTab != null && rememberedTab >= 0 &&
                    (state.navButtons.isEmpty() || rememberedTab < state.navButtons.size())) {
                state.selectedTabIndex = rememberedTab;
                TAB_RESTORED.add(screen);
            }
        }

        Integer pendingTab = PENDING_TAB.get(screen);

        if (pendingTab != null && pendingTab >= 0 && pendingTab < state.navButtons.size()) {
            PENDING_TAB.remove(screen);
            int tabIndex = pendingTab;

            Minecraft.getInstance().execute(() -> {
                if (GuiUtils.getCurrentScreen() != screen || tabIndex >= state.navButtons.size()) {
                    return;
                }

                state.selectedTabIndex = tabIndex;
                LAST_TAB.put(getModId(screen), tabIndex);
                ButtonBase pendingButton = state.navButtons.get(tabIndex);
                var pendingListener = ((ButtonBaseAccessor) pendingButton).malilibui$getActionListener();

                if (pendingListener != null) {
                    pendingListener.actionPerformedWithButton(pendingButton, 0);
                }
            });
        }
    }

    /**
     * 屏蔽 MaLiLib 原生 switcher 与 MasaGadget 快速切换框。
     *
     * <p>Philia UI 接管后改用自绘模组切换菜单，因此这两个原生控件一律移位到屏幕外，
     * 既不绘制也不响应点击。移位（而非删除实例）可避免破坏 MaLiLib/MasaGadget
     * 自身的初始化与事件注册逻辑，是一种对第三方模组无侵入的隔离方式。</p>
     */
    private static void ensureModSwitcher(GuiConfigsBase configs, ConfigScreenState state) {
        WidgetDropDownList<ModInfo> switcher = ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget();

        if (switcher != null && switcher.getX() != -1000) {
            switcher.setPosition(-1000, -1000);
        }

        WidgetDropDownList<?> masaSwitcher = getMasaGadgetSwitcher(configs);

        if (masaSwitcher != null && masaSwitcher.getX() != -1000) {
            masaSwitcher.setPosition(-1000, -1000);
        }
    }

    /** 右上角强制关闭按钮的几何位置，与工作区右边缘对齐。 */
    private static int[] closeButtonBounds(ConfigScreenState state) {
        ConfigLayout layout = state.layout;
        return new int[] {
                layout.contentX + layout.contentW - CLOSE_BUTTON_SIZE,
                layout.panelY + 4,
                CLOSE_BUTTON_SIZE,
                CLOSE_BUTTON_SIZE
        };
    }

    /** 点击叉号：直接回到游戏，不经过 malilib 的父界面栈。 */
    public static boolean onCloseButtonClick(GuiBase screen, double mouseX, double mouseY) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || state.layout == null) {
            return false;
        }

        int[] b = closeButtonBounds(state);

        if (mouseX < b[0] || mouseX > b[0] + b[2] || mouseY < b[1] || mouseY > b[1] + b[3]) {
            return false;
        }

        // GuiBase.openGui(null) 内部调用各版本对应的 Minecraft.setScreen(null)，
        // 避免 1.21.11 与 26.x 方法名不同导致的兼容问题。
        GuiBase.openGui(null);
        return true;
    }

    private static boolean hasModSwitcher(ConfigScreenState state) {
        return state.screen instanceof GuiConfigsBase configs &&
                ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget() != null;
    }

    public static boolean is26x() {
        try {
            Class.forName("net.minecraft.client.gui.GuiGraphicsExtractor");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static boolean isTabButton(ButtonBase button) {
        int y = button.getY();
        String label = ((ButtonBaseAccessor) button).malilibui$getDisplayString();

        // 渲染层页面的“层级：… / 轴向：…”是内容控件，不是页签。
        if (label != null && (label.contains("：") || label.contains(":"))) {
            return false;
        }

        return y >= 0 && y <= TAB_STRIP_MAX_Y &&
                button.getHeight() > 0 && button.getHeight() <= TAB_MAX_HEIGHT &&
                button.getWidth() > 0;
    }

    private static void ensureList(GuiConfigsBase configs, ConfigScreenState state) {
        ConfigLayout layout = state.layout;
        GuiListBaseAccessor listAccess = (GuiListBaseAccessor) configs;
        WidgetListBase<?, ?> widget = listAccess.malilibui$getListWidget();

        if (widget == null) {
            return;
        }

        WidgetListBaseAccessor widgetAccess = (WidgetListBaseAccessor) widget;
        boolean recreated = false;
        boolean positionOk = widgetAccess.malilibui$getListPosX() == layout.listX &&
                widgetAccess.malilibui$getListPosY() == layout.listY;

        if (!positionOk) {
            listAccess.malilibui$reCreateListWidget();

            widget = listAccess.malilibui$getListWidget();

            if (widget == null) {
                return;
            }

            widgetAccess = (WidgetListBaseAccessor) widget;
            recreated = true;
        }

        boolean needsRebuild = recreated;

        if (widgetAccess.malilibui$getBrowserWidth() != layout.listW ||
                widgetAccess.malilibui$getBrowserHeight() != layout.listH) {
            widget.setSize(layout.listW, layout.listH);
            ((WidgetListBaseAccessor) widget).malilibui$setBrowserEntriesOffsetY(0);
            needsRebuild = true;
        }

        if (widget instanceof WidgetListConfigOptionsBase<?, ?> configList) {
            WidgetListConfigOptionsBaseAccessor configAccess = (WidgetListConfigOptionsBaseAccessor) configList;
            int requested = ((GuiConfigsBaseAccessor) configs).malilibui$getConfigWidth();
            int maxAllowed = Math.max(80, layout.listW - 170);
            int desired = Math.min(requested, maxAllowed);

            if (configAccess.malilibui$getConfigWidth() != desired) {
                configAccess.malilibui$setConfigWidth(desired);
                needsRebuild = true;
            }
        }

        if (needsRebuild) {
            widget.initGui();
        }

        GuiScrollBar listBar = ((WidgetListBaseAccessor) widget).malilibui$getScrollBar();
        ((GuiScrollBarAccessor) listBar).malilibui$setBackgroundColor(0x44000000);
        ((GuiScrollBarAccessor) listBar).malilibui$setForegroundColor(0xFFFFFFFF);

        // “文本/滑块”切换按钮重建界面后，在该列表 widget 完成所有重建后恢复滚动位置。
        // ensureList 在每一帧渲染前运行，此时 listBar 已是最终实例，恢复不会被后续重建冲掉。
        if (hasPendingRebuildScroll()) {
            int restoreTo = consumeRebuildScroll();
            WidgetListBaseAccessor wa = (WidgetListBaseAccessor) widget;
            GuiScrollBar bar = wa.malilibui$getScrollBar();
            bar.setValue(Math.max(0, Math.min(restoreTo, bar.getMaxValue())));
            wa.malilibui$setLastScrollbarPosition(-1);
            wa.malilibui$reCreateListEntryWidgets();
        }

        state.listWidget = widget;
    }

    /**
     * 为 MiniHUD 形状管理器界面重制布局：把列表移到内容区，
     * 并把新增 / 删除等按钮按内容区坐标重新摆放。
     *
     * <p>形状页的 TAB 按钮同样保持原对象，只移动位置；切换页签时
     * 由 {@code initGui()} 重建后再次应用。</p>
     */
    private static void ensureShapeManagerLayout(GuiBase screen, ConfigScreenState state) {
        ConfigLayout layout = state.layout;
        int screenWidth = screen.getScreenWidth();
        int deltaLeft = layout.listX - 10;
        int deltaRight = (layout.contentX + layout.contentW - 6) - screenWidth;

        GuiBaseAccessor access = (GuiBaseAccessor) screen;

        for (ButtonBase button : access.malilibui$getButtons()) {
            if (state.navButtons.contains(button) || isMiniHudActionButton(button)) {
                continue;
            }

            int[] origin = STANDALONE_CONTROL_ORIGINS.computeIfAbsent(button,
                    b -> new int[] { ((ButtonBase) b).getX(), ((ButtonBase) b).getY() });
            int dx = origin[0] < screenWidth / 2 ? deltaLeft : deltaRight;
            button.setPosition(origin[0] + dx, origin[1]);
        }

        for (WidgetBase widget : access.malilibui$getWidgets()) {
            if (widget instanceof ButtonBase button && isMiniHudActionButton(button)) {
                continue;
            }

            int[] origin = STANDALONE_CONTROL_ORIGINS.computeIfAbsent(widget,
                    w -> new int[] { ((WidgetBase) w).getX(), ((WidgetBase) w).getY() });
            int dx = origin[0] < screenWidth / 2 ? deltaLeft : deltaRight;
            widget.setPosition(origin[0] + dx, origin[1]);
        }

        int actionRight = layout.contentX + layout.contentW - 22;
        int actionBottom = layout.panelY + 38;
        for (ButtonBase actionButton : access.malilibui$getButtons()) {
            if (isMiniHudActionButton(actionButton)) {
                ((ButtonBaseAccessor) actionButton).malilibui$setVisible(true);
                actionButton.setPosition(actionRight - actionButton.getWidth(), actionButton.getY());
                actionRight -= actionButton.getWidth() + 6;
                actionBottom = Math.max(actionBottom, actionButton.getY() + actionButton.getHeight() + 6);
            }
        }
        for (WidgetBase widget : access.malilibui$getWidgets()) {
            if (widget instanceof ButtonBase actionButton && isMiniHudActionButton(actionButton)) {
                ((ButtonBaseAccessor) actionButton).malilibui$setVisible(true);
                actionButton.setPosition(actionRight - actionButton.getWidth(), actionButton.getY());
                actionRight -= actionButton.getWidth() + 6;
                actionBottom = Math.max(actionBottom, actionButton.getY() + actionButton.getHeight() + 6);
            }
        }

        GuiListBaseAccessor listAccess = (GuiListBaseAccessor) screen;
        WidgetListBase<?, ?> list = listAccess.malilibui$getListWidget();

        if (list != null) {
            WidgetListBaseAccessor listBounds = (WidgetListBaseAccessor) list;
            int listTop = Math.max(layout.panelY + 38, actionBottom + 24);
            int totalWidth = layout.contentW - 22;
            int browserWidth = totalWidth - 10;
            int listHeight = layout.panelY + layout.panelH - listTop - 6;
            listBounds.malilibui$setListPosX(layout.contentX);
            listBounds.malilibui$setListPosY(listTop);
            // 必须经过原生 setSize()：它会同步刷新 browserEntriesStartX/Y，
            // 也就是滚动条轨道的绘制起点。只改 posX/posY 时，窗口缩小再放大后
            // 起点仍停留在小窗口时的旧值，滚动条会从顶部压到“导入/添加形状”按钮上。
            list.setSize(totalWidth, Math.max(40, listHeight - 2));
            listBounds.malilibui$setTotalHeight(Math.max(40, listHeight));
            listBounds.malilibui$setBrowserWidth(browserWidth);
            listBounds.malilibui$setBrowserHeight(Math.max(40, listHeight - 2));
            listBounds.malilibui$setBrowserEntryWidth(browserWidth - 9);
            listBounds.malilibui$refreshBrowserEntries();
        }

        int leftMostAction = layout.contentX + layout.contentW;
        for (ButtonBase actionButton : access.malilibui$getButtons()) {
            if (isMiniHudActionButton(actionButton)) {
                leftMostAction = Math.min(leftMostAction, actionButton.getX());
            }
        }
        for (WidgetBase widget : access.malilibui$getWidgets()) {
            if (isMiniHudActionButton(widget instanceof ButtonBase button ? button : null)
                    || !widget.getClass().getName().contains("DropDown")) {
                continue;
            }
            widget.setPosition(leftMostAction - widget.getWidth() - 6, widget.getY());
        }

        state.ready = true;
    }

    /** 底部锚定控件（相对屏幕高度定位）不参与顶部基准的位移。 */
    private static boolean isBottomAnchored(int originY, GuiBase screen) {
        return screen.getScreenHeight() - originY <= BOTTOM_ANCHOR_MARGIN;
    }

    private static void positionStandaloneControls(GuiBase screen, ConfigScreenState state) {
        ConfigLayout layout = state.layout;
        int deltaX = layout.listX - RENDER_LAYER_CONTROLS_X;
        int deltaY = layout.listY - RENDER_LAYER_CONTROLS_Y;

        // 形状编辑器的原生控件从 y≈20 开始（显示名称输入框就在 y=32），
        // 而渲染层页面从 y≈60 开始。若沿用渲染层的 60 基准，顶部控件会被
        // 向上推到顶栏，与自绘的模组切换框/搜索框重叠。这里为形状编辑器
        // 单独计算内容区基准，把顶部控件放进工作区。
        boolean shapeEditor = isMiniHudShapeEditor(screen);
        int shapeTopDeltaY = layout.listY + 4 - SHAPE_EDITOR_TOP_Y;

        if (deltaX == 0 && deltaY == 0) {
            return;
        }

        GuiBaseAccessor access = (GuiBaseAccessor) screen;

        for (ButtonBase button : access.malilibui$getButtons()) {
            if (state.navButtons.contains(button)) {
                continue;
            }

            int[] origin = STANDALONE_CONTROL_ORIGINS.computeIfAbsent(button,
                    b -> new int[] { ((ButtonBase) b).getX(), ((ButtonBase) b).getY() });
            int dy = shapeEditor && !isBottomAnchored(origin[1], screen) ? shapeTopDeltaY : deltaY;

            // 形状编辑器底部锚定的按钮（渲染中心/透视渲染等）原生就是相对屏幕右边缘
            // 定位，不应套用内容区的 deltaX 右移（会被推出内容区/屏幕）。改为保持相对
            // 内容区右边缘（比屏幕右边缘靠左 margin）的原始偏移。
            if (shapeEditor && isBottomAnchored(origin[1], screen)) {
                button.setPosition(origin[0] - layout.margin, origin[1] + dy);
            } else {
                button.setPosition(origin[0] + deltaX, origin[1] + dy);
            }
        }

        for (WidgetBase widget : access.malilibui$getWidgets()) {
            int[] origin = STANDALONE_CONTROL_ORIGINS.computeIfAbsent(widget,
                    w -> new int[] { ((WidgetBase) w).getX(), ((WidgetBase) w).getY() });
            int dy = shapeEditor && !isBottomAnchored(origin[1], screen) ? shapeTopDeltaY : deltaY;

            if (shapeEditor && isBottomAnchored(origin[1], screen)) {
                widget.setPosition(origin[0] - layout.margin, origin[1] + dy);
            } else {
                widget.setPosition(origin[0] + deltaX, origin[1] + dy);
            }
        }

        for (TextFieldWrapper<? extends GuiTextFieldGeneric> wrapper : access.malilibui$getTextFields()) {
            GuiTextFieldGeneric field = wrapper.textField();

            if (field == null) {
                continue;
            }

            int[] origin = STANDALONE_FIELD_ORIGINS.computeIfAbsent(field,
                    f -> new int[] { f.getX(), f.getY() });
            int nx = origin[0] + deltaX;
            int ny = origin[1] + (shapeEditor && !isBottomAnchored(origin[1], screen)
                    ? shapeTopDeltaY : deltaY);

            // 每帧对齐到“同一行”的 +/- 按钮当前坐标，交给原生点击后自行维护。
            // 必须同时限制按钮的 Y 与字段的 Y 接近：形状编辑器的 X/Y/Z 坐标框、
            // 渲染层的最高层/最低层输入框，x 坐标和宽度完全相同，只按 x 匹配会把
            // 多行输入框全部对齐到第一行的按钮，导致数字框挤成一团。
            for (ButtonBase adjustButton : access.malilibui$getButtons()) {
                if (state.navButtons.contains(adjustButton)
                        || Math.abs(adjustButton.getX() - (nx + field.getWidth() + 3)) > 6
                        || Math.abs(adjustButton.getY() - ny) > 12) {
                    continue;
                }

                ny = adjustButton.getY();
                break;
            }
            field.setX(nx);
            field.setY(ny);
            field.setPosition(nx, ny);
            field.setXWrapper(nx);
            field.setYWrapper(ny);
            ((com.github.bunnyi116.malilibui.mixin.accessor.AbstractWidgetAccessor) field)
                    .malilibui$setWidgetX(nx);
            ((com.github.bunnyi116.malilibui.mixin.accessor.AbstractWidgetAccessor) field)
                    .malilibui$setWidgetY(ny);

            // 关键：Minecraft 的 EditBox 把文字绘制位置缓存在 textX/textY 中。
            // MaLiLib 的 GuiTextFieldGeneric 覆盖了 setX/setY，直接写自己的 x/y，
            // 不会走 EditBox 的刷新逻辑，于是首次进入时框移动了、数字仍留在原位；
            // 点击 +/- 会触发 setValue() 顺带刷新缓存，数字才跳回框内。
            // 移动之后显式刷新一次缓存，让数字从第一帧就与输入框对齐。
            ((com.github.bunnyi116.malilibui.mixin.accessor.EditBoxAccessor) field)
                    .malilibui$refreshTextPosition();
        }
    }

    /* ------------------------------------------------------------------ *
     *  列表控件创建的 mixin 会读取这里生成的布局坐标。
     * ------------------------------------------------------------------ */

    public static boolean hasLayout(GuiBase screen) {
        ConfigScreenState state = STATES.get(screen);

        return state != null && state.ready && state.layout != null;
    }

    /** 只在被我们接管的 malilib 界面里替换下拉框样式。 */
    public static boolean shouldStyleDropdown() {
        Screen current = GuiUtils.getCurrentScreen();
        return current instanceof GuiBase gui && hasLayout(gui);
    }

    /**
     * Hana beta30 打印机的页面本身不适配，但右上角的模组切换下拉框
     * 必须保持与其它界面一致的 Philia UI 样式。
     */
    public static boolean shouldStyleDropdown(WidgetDropDownList<?> dropdown) {
        if (shouldStyleDropdown()) {
            return true;
        }

        Screen current = GuiUtils.getCurrentScreen();

        if (!(current instanceof GuiConfigsBase configs) || !isUnstyledPrinter(configs)) {
            return false;
        }

        WidgetDropDownList<ModInfo> switcher =
                ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget();

        return switcher == dropdown;
    }

    public static boolean isNavButton(GuiBase screen, ButtonBase button) {
        ConfigScreenState state = STATES.get(screen);

        return state != null && state.ready && state.navButtons.contains(button);
    }

    /* ------------------------------------------------------------------ *
     *  渲染阶段的导航绘制；原版按钮绘制会被跳过。
     * ------------------------------------------------------------------ */

    /**
     * 绘制整块新的界面背景（替代原版背景绘制）。
     */
    public static void drawBackground(GuiBase screen, GuiContext ctx, int mouseX, int mouseY) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || state.layout == null) {
            return;
        }

        ConfigLayout layout = state.layout;

        UiTheme.fill(ctx, 0, 0, layout.screenW, layout.screenH, 0x55000000);

        int topH = Math.max(26, layout.sidebarY - layout.panelY);

        if (layout.hasSidebar) {
            int treeBarX = layout.sidebarX + layout.sidebarW + 2;
            int treeBarTop = layout.navY;
            int treeBarBottom = layout.listY + layout.listH + 6;
            treeBarHovered = mouseX >= treeBarX && mouseX <= treeBarX + 8 &&
                    mouseY >= treeBarTop && mouseY <= treeBarBottom;
            drawSidebar(ctx, state);
        }

        int wellMargin = layout.compact ? 4 : WELL_MARGIN;
        int wellH = layout.listH + layout.pad - 4;
        UiTheme.fill(ctx, layout.contentX, layout.listY, layout.contentW, wellH, 0x55000000);

        drawContentHeader(ctx, state);
        drawSearchBar(ctx, state);
        drawCloseButton(ctx, state, mouseX, mouseY);
    }

    /** 绘制顶栏最右侧的强制退出按钮，与搜索框同高、与工作区右边缘对齐。 */
    private static void drawCloseButton(GuiContext ctx, ConfigScreenState state,
                                        int mouseX, int mouseY) {
        int[] b = closeButtonBounds(state);
        boolean hovered = mouseX >= b[0] && mouseX <= b[0] + b[2]
                && mouseY >= b[1] && mouseY <= b[1] + b[3];

        UiTheme.drawGlassField(ctx, b[0], b[1], b[2], b[3], hovered);
        UiTheme.drawCenteredGlyph(ctx, "×", b[0], b[1], b[2], b[3],
                hovered ? 0xFFFFFFFF : UiTheme.ACCENT_PINK, false);
    }

    /**
     * 右上角模组切换器拥有最高点击优先级，避免被搜索框抢走。
     */
    public static boolean onSwitcherClick(GuiBase screen, MouseButtonEvent click, boolean doubleClick) {
        if ((!hasLayout(screen) && !isUnstyledPrinter(screen))
                || !(screen instanceof GuiConfigsBase configs)) {
            return false;
        }

        WidgetDropDownList<ModInfo> switcher = ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget();

        if (switcher == null) {
            return false;
        }

        int mouseX = (int) click.x();
        int mouseY = (int) click.y();
        boolean inside = switcher.isMouseOver(mouseX, mouseY);
        boolean open = ((WidgetDropDownListAccessor) switcher).malilibui$isOpen();
        boolean insideOpenList = open && mouseX >= switcher.getX()
                && mouseX <= switcher.getX() + switcher.getWidth()
                && mouseY >= switcher.getY() && mouseY <= switcher.getY() + 220;

        if (!inside && !insideOpenList) {
            return false;
        }

        ConfigScreenState state = STATES.get(screen);

        if (state != null) {
            if (state.searchField != null) {
                state.searchField.setFocused(false);
            }

            state.searchActive = false;
        }

        return switcher.onMouseClicked(click, doubleClick) || inside;
    }

    /**
     * 右上角切换器展开时，滚轮优先滚动它自己的列表，不能穿透到下方工作区。
     */
    public static boolean onSwitcherScroll(GuiBase screen, double mouseX, double mouseY,
                                           double horizontal, double vertical) {
        if ((!hasLayout(screen) && !isUnstyledPrinter(screen))
                || !(screen instanceof GuiConfigsBase configs)) {
            return false;
        }

        WidgetDropDownList<ModInfo> switcher = ((GuiConfigsBaseAccessor) configs).malilibui$getModSwitchWidget();

        if (switcher == null) {
            return false;
        }

        WidgetDropDownListAccessor accessor = (WidgetDropDownListAccessor) switcher;

        if (!accessor.malilibui$isOpen()) {
            return false;
        }

        double left = switcher.getX();
        double top = switcher.getY();
        double right = left + switcher.getWidth() + accessor.malilibui$getScrollbarWidth();
        double bottom = top + switcher.getHeight() + accessor.malilibui$getMaxHeight();

        if (mouseX < left || mouseX > right || mouseY < top || mouseY > bottom) {
            return false;
        }

        switcher.onMouseScrolledImpl(mouseX, mouseY, horizontal, vertical);
        return true;
    }

    /* ------------------------------------------------------------------ *
     *  Philia UI 自绘模组切换菜单
     *  完全独立于 MaLiLib 原生 switcher 与 MasaGadget 快速切换框：数据取自
     *  ModTree（覆盖全部 masa 系模组），点击 / 滚动 / 绘制全部自主处理，
     *  展开时独占点击，杜绝穿透到工作区误选配置项。
     * ------------------------------------------------------------------ */

    /** 自绘切换菜单按钮矩形：{x, y, w, h}，与关闭按钮同处顶栏、紧邻其左侧。 */
    private static int[] modSwitcherBounds(ConfigScreenState state) {
        ConfigLayout layout = state.layout;
        int closeX = layout.contentX + layout.contentW - CLOSE_BUTTON_SIZE;
        int x = closeX - TOP_BAR_GAP - MOD_SWITCHER_W;
        int y = layout.panelY + 4;
        return new int[] { x, y, MOD_SWITCHER_W, MOD_SWITCHER_H };
    }

    /**
     * 展开列表矩形：{x, y, w, h}。与触发按钮完全等宽、左右边缘对齐，
     * 避免出现「弹出的框比按钮宽」的违和感（与 MasaGadget 主题化下拉一致）。
     */
    private static int[] modSwitcherListBounds(ConfigScreenState state, int entryCount) {
        int[] b = modSwitcherBounds(state);
        int listX = b[0];
        int listW = b[2];
        int visible = Math.min(MOD_SWITCHER_MAX_VISIBLE, Math.max(1, entryCount));
        int listH = visible * MOD_SWITCHER_ROW_H + 2;
        return new int[] { listX, b[1] + b[3], listW, listH };
    }

    /** 当前模组在切换菜单里显示的正式名称（优先用注册表 modName，兜底按 id 美化）。 */
    private static String currentModDisplayName(GuiBase screen) {
        String modId = getModId(screen);

        for (ModTree.ModEntry entry : ModTree.snapshot()) {
            if (entry.info().modId().equals(modId)) {
                return entry.info().modName();
            }
        }

        return prettyModName(modId);
    }

    /**
     * 绘制自绘切换菜单：收起态为顶栏按钮，展开态为浮在内容之上的模组列表。
     * 由 {@code GuiBaseMixin.afterDrawHoveredWidget} 在所有控件之后调用，
     * 保证展开列表始终盖在工作区内容之上。
     */
    public static void drawModSwitcherMenu(GuiContext ctx, GuiBase screen, int mouseX, int mouseY) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || state.layout == null) {
            return;
        }

        int[] b = modSwitcherBounds(state);
        boolean btnHover = mouseX >= b[0] && mouseX <= b[0] + b[2]
                && mouseY >= b[1] && mouseY <= b[1] + b[3];
        String current = currentModDisplayName(screen);

        UiTheme.drawDropdownField(ctx, b[0], b[1], b[2], b[3], btnHover || state.modSwitcherOpen);
        UiTheme.text(ctx, UiTheme.trim(ctx.fontRenderer(), current, b[2] - 22),
                b[0] + 4, b[1] + 4, UiTheme.NAV_TEXT_ACTIVE, false);
        UiTheme.drawCenteredGlyph(ctx, state.modSwitcherOpen ? "▲" : "▼",
                b[0] + b[2] - 18, b[1], 14, b[3], UiTheme.ACCENT_PINK, false);

        if (!state.modSwitcherOpen) {
            return;
        }

        List<ModTree.ModEntry> entries = ModTree.snapshot();
        int[] lb = modSwitcherListBounds(state, entries.size());
        int maxScroll = Math.max(0, entries.size() - MOD_SWITCHER_MAX_VISIBLE);
        state.modSwitcherScroll = Math.max(0, Math.min(maxScroll, state.modSwitcherScroll));

        // 与 DropdownRenderer（MasaGadget 主题化下拉）完全一致：半透明黑底 +
        // 深色主题边框，不再使用刺眼的半透明白色描边。
        UiTheme.fill(ctx, lb[0], lb[1], lb[2], lb[3], 0xCC000000);
        UiTheme.outline(ctx, lb[0], lb[1], lb[2], lb[3], UiTheme.FIELD_BORDER);

        int start = state.modSwitcherScroll;
        int end = Math.min(start + MOD_SWITCHER_MAX_VISIBLE, entries.size());
        int barW = maxScroll > 0 ? MOD_SWITCHER_SCROLLBAR_W : 0;
        String currentId = getModId(screen);

        for (int i = start; i < end; ++i) {
            int rowY = lb[1] + 1 + (i - start) * MOD_SWITCHER_ROW_H;
            boolean rowHover = mouseX >= lb[0] && mouseX < lb[0] + lb[2] - barW
                    && mouseY >= rowY && mouseY < rowY + MOD_SWITCHER_ROW_H;
            ModTree.ModEntry entry = entries.get(i);
            boolean selected = entry.info().modId().equals(currentId);
            int bg = (i & 1) == 0 ? 0x18000000 : 0x24000000;

            if (selected) {
                bg = 0x22F2A7D8;
            }
            if (rowHover) {
                bg = 0x44F2A7D8;
            }

            UiTheme.fill(ctx, lb[0], rowY, lb[2] - barW, MOD_SWITCHER_ROW_H, bg);
            UiTheme.text(ctx, UiTheme.trim(ctx.fontRenderer(), entry.info().modName(), lb[2] - barW - 10),
                    lb[0] + 4, rowY + 4,
                    (rowHover || selected) ? UiTheme.ACCENT_PINK : UiTheme.NAV_TEXT, false);
        }

        if (barW > 0) {
            int trackX = lb[0] + lb[2] - barW;
            UiTheme.fill(ctx, trackX, lb[1] + 1, barW, lb[3] - 2, 0x33000000);
            int thumbH = Math.max(20, (lb[3] - 2) * MOD_SWITCHER_MAX_VISIBLE / Math.max(1, entries.size()));
            int maxThumbY = Math.max(0, lb[3] - 2 - thumbH);
            int thumbY = lb[1] + 1 + maxThumbY * start / maxScroll;
            UiTheme.fill(ctx, trackX + 1, thumbY, barW - 2, thumbH, UiTheme.SCROLL_THUMB);
        }
    }

    /**
     * 自绘切换菜单的点击处理，拥有最高优先级。
     * 展开状态下无论点在按钮、列表还是列表外，一律消费事件：
     * 点列表项切换模组，点其它位置关闭菜单——绝不穿透到工作区误选配置项。
     */
    public static boolean onModSwitcherClick(GuiBase screen, MouseButtonEvent click, boolean doubleClick) {
        if (!hasLayout(screen)) {
            // 未接管的界面（如 Hana 打印机）仍用原生 switcher 的点击增强。
            return onSwitcherClick(screen, click, doubleClick);
        }

        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || state.layout == null) {
            return false;
        }

        int mouseX = (int) click.x();
        int mouseY = (int) click.y();
        int[] b = modSwitcherBounds(state);

        boolean inButton = mouseX >= b[0] && mouseX <= b[0] + b[2]
                && mouseY >= b[1] && mouseY <= b[1] + b[3];

        if (inButton) {
            state.modSwitcherOpen = !state.modSwitcherOpen;
            state.modSwitcherScroll = 0;

            if (state.searchField != null) {
                state.searchField.setFocused(false);
            }

            state.searchActive = false;
            // 本次按下被菜单消费，松手事件也必须吞掉，否则 MaLiLib 会在
            // mouseReleased 阶段把这次释放分发给被点位置的配置项。
            state.modSwitcherSwallowRelease = true;
            return true;
        }

        if (!state.modSwitcherOpen) {
            // 本次按下不归菜单处理：清掉可能残留的标记，避免误吞下一次释放。
            state.modSwitcherSwallowRelease = false;
            return false;
        }

        // 展开态：列表内点击选中模组，列表外点击仅关闭；两种都消费事件，防止穿透。
        List<ModTree.ModEntry> entries = ModTree.snapshot();
        int[] lb = modSwitcherListBounds(state, entries.size());

        if (mouseX >= lb[0] && mouseX <= lb[0] + lb[2]
                && mouseY >= lb[1] && mouseY <= lb[1] + lb[3]) {
            int row = (mouseY - lb[1] - 1) / MOD_SWITCHER_ROW_H + state.modSwitcherScroll;

            if (row >= 0 && row < entries.size()) {
                state.modSwitcherOpen = false;
                ModTree.ModEntry entry = entries.get(row);
                GuiBase target = entry.info().configScreenSupplier().get();

                if (target != null) {
                    SUPPRESS_AUTO_SCROLL_MOD = entry.info().modId();
                    prepareTargetGui(target, -1);
                    GuiBase.openGui(target);
                }
            }

            // 打开新界面后这次释放属于切换动作，不能落到新界面的配置项上。
            state.modSwitcherSwallowRelease = true;
            return true;
        }

        state.modSwitcherOpen = false;
        state.modSwitcherSwallowRelease = true;
        return true;
    }

    /**
     * 释放事件处理：与 {@link #onModSwitcherClick} 成对。菜单消费了本次按下时，
     * 对应的释放也必须吞掉——MaLiLib 的配置项（开关、按钮、滑块）真正触发动作
     * 发生在 mouseReleased 阶段，只拦 mouseClicked 仍会穿透到工作区。
     */
    public static boolean onModSwitcherReleased(GuiBase screen) {
        if (!hasLayout(screen)) {
            return false;
        }

        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready) {
            return false;
        }

        if (state.modSwitcherSwallowRelease) {
            state.modSwitcherSwallowRelease = false;
            return true;
        }

        return false;
    }

    /** 展开态下滚轮只滚动模组列表，不穿透到工作区配置列表。 */
    public static boolean onModSwitcherScroll(GuiBase screen, double mouseX, double mouseY,
                                              double horizontal, double vertical) {
        if (!hasLayout(screen)) {
            return onSwitcherScroll(screen, mouseX, mouseY, horizontal, vertical);
        }

        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || !state.modSwitcherOpen) {
            return false;
        }

        List<ModTree.ModEntry> entries = ModTree.snapshot();
        int[] lb = modSwitcherListBounds(state, entries.size());

        if (mouseX < lb[0] || mouseX > lb[0] + lb[2]
                || mouseY < lb[1] || mouseY > lb[1] + lb[3]) {
            return false;
        }

        int maxScroll = Math.max(0, entries.size() - MOD_SWITCHER_MAX_VISIBLE);
        state.modSwitcherScroll = Math.max(0, Math.min(maxScroll,
                state.modSwitcherScroll - (int) Math.signum(vertical)));
        return true;
    }

    public static boolean shouldHideNativeSearchBar() {
        Screen screen = GuiUtils.getCurrentScreen();
        return screen instanceof GuiBase && hasLayout((GuiBase) screen);
    }

    public static boolean isSearchField(GuiTextFieldGeneric field) {
        for (ConfigScreenState state : STATES.values()) {
            if (state.searchField == field) {
                return true;
            }
        }

        return false;
    }

    private static void drawSearchBar(GuiContext ctx, ConfigScreenState state) {
        GuiTextFieldGeneric field = state.searchField;

        if (field == null) {
            return;
        }

        int x = field.getX();
        int y = field.getY();
        int w = field.getWidth();
        int h = field.getHeight();

        boolean focused = field.isFocused();
        UiTheme.fill(ctx, x, y, w, h, focused ? 0xCC000000 : 0x99000000);

        String text = field.getValue();

        if (text == null || text.isEmpty()) {
            UiTheme.text(ctx, "Search...", x + 6, y + 4, 0xFF8B93AD, false);
        } else {
            UiTheme.text(ctx, UiTheme.trim(ctx.fontRenderer(), text, w - 12),
                    x + 6, y + 4, 0xFFFFFFFF, false);
        }

        if (focused && (System.currentTimeMillis() / 500L) % 2L == 0L) {
            String shown = text == null ? "" : UiTheme.trim(ctx.fontRenderer(), text, w - 12);
            UiTheme.fill(ctx, x + 7 + ctx.fontRenderer().width(shown), y + 4, 1, h - 8,
                    0xFFFFFFFF);
        }
    }

    private static void drawSidebar(GuiContext ctx, ConfigScreenState state) {
        ConfigLayout layout = state.layout;
        String modName = prettyModName(getModId(state.screen));

        UiTheme.fill(ctx, layout.sidebarX, layout.sidebarY, layout.sidebarW, layout.sidebarH,
                0x00000000);


        int badgeY = layout.panelY + 4;
        UiTheme.fill(ctx, layout.sidebarX + 1, badgeY, layout.sidebarW + 9, 18,
                0x33000000);
        BadgeRenderer.draw(ctx, layout.sidebarX + 10, badgeY, Math.max(40, layout.sidebarW - 10));

        drawModTree(ctx, state);
    }

    /** 绘制左侧模组树导航（2.0 版使用独立坐标，不依赖原版控件位置）。 */
    private static void drawModTree(GuiContext ctx, ConfigScreenState state) {
        ConfigLayout layout = state.layout;

        for (int i = 0; i < state.treeRows.size(); i++) {
            ConfigScreenState.TreeRow row = state.treeRows.get(i);

            if (!row.tab()) {
                int lastY = row.y() + row.h();
                for (int j = i + 1; j < state.treeRows.size(); j++) {
                    ConfigScreenState.TreeRow next = state.treeRows.get(j);
                    if (!next.tab()) {
                        break;
                    }
                    lastY = next.y() + next.h();
                }

                int boxY = row.y();
                int boxH = lastY - row.y();
                int clipTop = Math.max(boxY, layout.navY);
                int clipBottom = Math.min(boxY + boxH, layout.listY + layout.listH + 6);
                if (clipTop < clipBottom) {
                    UiTheme.fill(ctx, layout.sidebarX + 1, clipTop, layout.sidebarW,
                            clipBottom - clipTop, 0x66000000);
                }
            }

            int x = row.x();
            int y = row.y();
            int w = row.w();
            int h = row.h();

            if (y + h <= layout.navY || y >= layout.listY + layout.listH + 6) {
                continue;
            }

            int drawTop = Math.max(y, layout.navY);
            int drawBottom = Math.min(y + h, layout.listY + layout.listH + 6);

            if (row.tab()) {
                if (row.selected() && drawBottom > drawTop) {
                    UiTheme.fill(ctx, layout.sidebarX + 1, drawTop, layout.sidebarW, drawBottom - drawTop, 0x22000000);
                    UiTheme.fill(ctx, layout.sidebarX + 1, drawTop, 3, drawBottom - drawTop, UiTheme.TEXT_ACCENT);
                }

                if (y >= layout.navY - 2 && y + h <= layout.listY + layout.listH + 6) {
                    UiTheme.text(ctx, row.name(), x + 8, y + (h - 8) / 2,
                            row.selected() ? UiTheme.TEXT_TITLE : 0xFFC0C0C0, row.selected());
                }
            } else {
                if (drawBottom > drawTop) {
                    UiTheme.fill(ctx, layout.sidebarX + 1, drawTop, layout.sidebarW, drawBottom - drawTop,
                            row.selected() ? 0xA0000000 : 0x80000000);
                }

                if (row.selected() && drawBottom > drawTop) {
                    UiTheme.fill(ctx, layout.sidebarX + 1, drawTop, 3, drawBottom - drawTop, UiTheme.TEXT_ACCENT);
                }

                if (y >= layout.navY - 2 && y + 12 <= layout.listY + layout.listH + 6) {
                    UiTheme.text(ctx, row.name(), x + 8, y + 3,
                            row.selected() ? UiTheme.TEXT_TITLE : 0xFFC0C0C0, row.selected());

                    if (!row.version().isEmpty()) {
                        UiTheme.text(ctx, UiTheme.trim(ctx.fontRenderer(), row.version(), layout.navW - 30),
                                x + 8, y + 12, 0xFF7A7A7A, false);
                    }
                }
            }
        }

        int viewTop = layout.navY;
        int viewBottom = layout.listY + layout.listH + 6;
        int viewH = Math.max(1, viewBottom - viewTop);
        int barX = layout.sidebarX + layout.sidebarW + 2;
        UiTheme.fill(ctx, barX, viewTop, 8, viewH, UiTheme.SCROLL_TRACK);

        if (state.treeContentH > viewH + 40) {
            int thumbH = Math.max(24, viewH * viewH / state.treeContentH);
            int maxScroll = Math.max(1, state.treeContentH - viewH);
            int thumbY = viewTop + (viewH - thumbH) * Math.min(state.treeScroll, maxScroll) / maxScroll;
            UiTheme.fill(ctx, barX + 1, thumbY, 6, thumbH,
                    treeBarHovered ? UiTheme.SCROLL_THUMB_HOVER : UiTheme.SCROLL_THUMB);
        }
    }

    /** 处理模组树区域的滚轮滚动，返回 true 表示事件已消费。 */
    public static boolean onTreeScroll(GuiBase screen, double mouseX, double mouseY, double vertical) {
        if (!hasLayout(screen)) {
            return false;
        }

        ConfigScreenState state = stateFor(screen);
        ConfigLayout layout = state.layout;


        if (mouseX < layout.sidebarX || mouseX > layout.sidebarX + layout.sidebarW ||
                mouseY < layout.sidebarY || mouseY > layout.sidebarY + layout.sidebarH) {
            return false;
        }

        int viewH = layout.listH;
        int max = Math.max(0, state.treeContentH - viewH);

        state.treeScroll = Math.max(0, Math.min(max,
                state.treeScroll - (int) Math.signum(vertical) * 20));
        TREE_SCROLL = state.treeScroll;

        return true;
    }

    /** 閹锋牕濮╁姘З閺夆剝妞傞幐澶愮炊閺嶅洤顤冮柌蹇旀纯閺傞缍呯純顔衡偓?*/
    public static boolean onTreeScrollbarDrag(GuiBase screen, double dragY) {
        if (!treeBarDragging || !hasLayout(screen)) {
            return false;
        }

        ConfigScreenState state = stateFor(screen);
        ConfigLayout layout = state.layout;
        int viewH = Math.max(1, layout.listH);
        int max = Math.max(0, state.treeContentH - viewH);
        int thumbH = Math.max(24, viewH * viewH / Math.max(state.treeContentH, viewH));
        int travel = Math.max(1, viewH - thumbH);
        state.treeScroll = Math.max(0, Math.min(max,
                state.treeScroll + (int) Math.round(dragY * max / travel)));
        TREE_SCROLL = state.treeScroll;

        return true;
    }

    /** 转发字符输入给重制后的搜索框；返回 true 表示事件已消费。 */
    public static boolean onSearchChar(GuiBase screen, int codepoint) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || state.searchField == null || !state.searchActive) {
            return false;
        }

        if (codepoint < 32 || codepoint == 127) {
            return false;
        }

        String text = state.searchField.getValue();

        if (text.length() < 64) {
            state.searchField.setValue(text + new String(Character.toChars(codepoint)));
            state.searchQuery = state.searchField.getValue();
        }

        return true;
    }

    /**
     * MaLiLib 在“设置快捷键”状态下会把按键交给 ConfigButtonKeybind.onKeyPressed，
     * 其中 ESC 表示清空该快捷键并退出监听。顶层 keyPressed 注入必须先放行，
     * 否则 ESC 会被当成“关闭界面”消费，导致无法用 ESC 取消快捷键。
     * 字段名在 MaLiLib 0.27~0.30 中一致；用反射避免 mixin accessor 的跨版本引用问题。
     */
    public static boolean isKeybindListening(GuiBase screen) {
        if (!(screen instanceof GuiConfigsBase)) {
            return false;
        }
        try {
            java.lang.reflect.Field field = GuiConfigsBase.class.getDeclaredField("activeKeybindButton");
            field.setAccessible(true);
            return field.get(screen) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean onSearchKey(GuiBase screen, int keyCode) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || state.searchField == null) {
            return false;
        }

        if (keyCode == 256) { // GLFW_KEY_ESCAPE
            if (state.searchActive) {
                // 绗竴娆?Esc 鍙€€鍑烘悳绱㈣緭鍏ワ紝鍐嶆寜涓€娆℃墠鍏抽棴鐣岄潰銆?
                state.searchField.setFocused(false);
                state.searchActive = false;
            } else {
                screen.onClose();
            }
            return true;
        }

        if (!state.searchActive) {
            return false;
        }

        if (keyCode == 259) { // GLFW_KEY_BACKSPACE
            String text = state.searchField.getValue();

            if (!text.isEmpty()) {
                state.searchField.setValue(text.substring(0, text.length() - 1));
                state.searchQuery = state.searchField.getValue();
            }

            return true;
        }

        if (keyCode == 257) { // GLFW_KEY_ENTER
            state.searchActive = false;
            state.searchField.setFocused(false);
            return true;
        }

        return false;
    }

    public static void onSearchBlur(GuiBase screen) {
        ConfigScreenState state = STATES.get(screen);

        if (state != null) {
            state.searchActive = false;
        }
    }

    public static boolean onSearchClick(GuiBase screen, double mouseX, double mouseY) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || state.searchField == null) {
            return false;
        }

        GuiTextFieldGeneric field = state.searchField;
        ConfigLayout layout = state.layout;

        // 妞よ埖鐖幖婊呭偍閸栧搫鐓欓弫纾嬵攽閸欘垳鍋ｉ敍宀勪缉閸忓秵鏋冪€涙顢嬮崘鍛村劥閸ф劖鐖ｉ崑蹇撴▕鐎佃壈鍤ч悙閫涚瑝娑擃厹鈧?
        // 右上角切换器优先：不要被搜索热区吃掉点击。
        for (WidgetBase widget : ((GuiBaseAccessor) screen).malilibui$getWidgets()) {
            if (widget instanceof WidgetDropDownList<?> && widget.isMouseOver((int) mouseX, (int) mouseY)) {
                field.setFocused(false);
                state.searchActive = false;
                return false;
            }
        }

        boolean inTopBar = mouseX >= field.getX() - 2 && mouseX <= field.getX() + field.getWidth() + 2 &&
                mouseY >= field.getY() - 2 && mouseY <= field.getY() + field.getHeight() + 2;

        if (!inTopBar) {
            // 鐐瑰嚮鍒閫€鍑烘悳绱㈣緭鍏ワ紝浣嗘妸鐐瑰嚮缁х画浜ょ粰涓嬮潰鐨勬帶浠躲€?
            field.setFocused(false);
            state.searchActive = false;
            return false;
        }

        for (fi.dy.masa.malilib.gui.wrappers.TextFieldWrapper<? extends GuiTextFieldGeneric> wrapper :
                ((GuiBaseAccessor) screen).malilibui$getTextFields()) {
            wrapper.setFocused(false);
        }

        if (screen instanceof fi.dy.masa.malilib.gui.GuiListBase<?, ?, ?> listBase) {
            fi.dy.masa.malilib.gui.widgets.WidgetListBase<?, ?> listWidget =
                    ((com.github.bunnyi116.malilibui.mixin.accessor.GuiListBaseAccessor) listBase)
                            .malilibui$getListWidget();
            fi.dy.masa.malilib.gui.widgets.WidgetSearchBar searchBar =
                    listWidget == null ? null : listWidget.getSearchBarWidget();

            if (searchBar != null) {
                ((com.github.bunnyi116.malilibui.mixin.accessor.WidgetSearchBarAccessor) searchBar)
                        .malilibui$getSearchBox().setFocused(false);
            }
        }

        field.setFocused(true);
        state.searchActive = true;
        return true;
    }

    public static boolean onTreeScrollbarClick(GuiBase screen, double mouseX, double mouseY) {
        treeBarDragging = false;
        if (!hasLayout(screen)) {
            return false;
        }

        ConfigScreenState state = stateFor(screen);
        ConfigLayout layout = state.layout;
        int barX = layout.sidebarX + layout.sidebarW + 2;

        if (mouseX < barX || mouseX > barX + 8) {
            return false;
        }

        int viewTop = layout.navY;
        int viewH = layout.listH;
        int max = Math.max(0, state.treeContentH - viewH);

        if (max <= 0 || mouseY < viewTop || mouseY > viewTop + viewH) {
            return false;
        }

        treeBarDragging = true;
        int thumbH = Math.max(24, viewH * viewH / Math.max(state.treeContentH, viewH));
        int travel = Math.max(1, viewH - thumbH);
        int rel = Math.max(0, Math.min(travel, (int) mouseY - viewTop - thumbH / 2));
        state.treeScroll = rel * max / travel;
        TREE_SCROLL = state.treeScroll;

        return true;
    }

    private static int layoutAccentX(int rowX) {
        return rowX + 1;
    }

    private static void drawContentHeader(GuiContext ctx, ConfigScreenState state) {
        ConfigLayout layout = state.layout;

        if (state.searchField != null) {
            return;
        }
        String currentTab = prettyModName(getModId(state.screen));

        if (currentTab == null || currentTab.isEmpty()) {
            currentTab = state.screen.getTitleString();
        }

        int titleWidth = layout.contentW - 40;

        if (hasModSwitcher(state)) {
            titleWidth -= 158;
        }

        if (currentTab != null && !currentTab.isEmpty()) {
            int accentY = layout.contentY + (layout.headerH - 12) / 2;
            int textY = layout.contentY + (layout.headerH - 8) / 2;

            UiTheme.fill(ctx, layout.contentX + 12, accentY, 3, 12,
                    UiTheme.TEXT_ACCENT);
            UiTheme.text(ctx, UiTheme.trim(ctx.fontRenderer(), currentTab, titleWidth),
                    layout.contentX + 21, textY, UiTheme.TEXT_TITLE, true);
        }

    }

    /**
     * 绘制一个导航 TAB；返回 true 表示该按钮属于导航栏且已在此处理（需跳过原版渲染）。
     */
    public static boolean drawNavButton(GuiBase screen, ButtonBase button, GuiContext ctx,
                                        int mouseX, int mouseY) {
        ConfigScreenState state = STATES.get(screen);

        if (state == null || !state.ready || !state.navButtons.contains(button)) {
            return false;
        }

        ButtonBaseAccessor access = (ButtonBaseAccessor) button;
        String label = access.malilibui$getDisplayString();
        boolean active = !access.malilibui$isEnabled();
        boolean hovered = mouseX >= button.getX() && mouseX < button.getX() + button.getWidth() &&
                mouseY >= button.getY() && mouseY < button.getY() + button.getHeight();

        UiTheme.drawNavTab(ctx, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                label, active, !active && hovered);

        return true;
    }

    private static String activeTabLabel(ConfigScreenState state) {
        for (ButtonBase button : state.navButtons) {
            ButtonBaseAccessor access = (ButtonBaseAccessor) button;

            if (!access.malilibui$isEnabled()) {
                return access.malilibui$getDisplayString();
            }
        }

        return null;
    }

    private static String getModId(GuiBase screen) {
        if (screen instanceof GuiConfigsBase configs) {
            String raw = configs.getModId();

            // ASA/OMMC 等自定义界面把显示名（如 "ASA"）当作 modId，
            // 注册表里真正的 modId 往往更长，这里统一映射回注册表 ID。
            var registry = fi.dy.masa.malilib.registry.Registry.CONFIG_SCREEN;

            if (registry != null && raw != null) {
                for (ModInfo info : registry.getAllModsWithConfigScreens()) {
                    if (info == null || info == ModInfo.NO_MOD) {
                        continue;
                    }

                    if (info.modId().equalsIgnoreCase(raw) || info.modName().equalsIgnoreCase(raw)) {
                        return info.modId();
                    }
                }
            }

            return raw;
        }

        String[] parts = screen.getClass().getName().split("\\.");

        for (int i = 1; i < parts.length; i++) {
            if ("masa".equals(parts[i - 1])) {
                return parts[i];
            }
        }

        return "config";
    }

    private static String prettyModName(String modId) {
        if (modId == null || modId.isEmpty()) {
            return "Config";
        }

        String name = modId.replace('_', ' ').replace('-', ' ');
        StringBuilder builder = new StringBuilder(name.length());

        for (String part : name.split(" ")) {
            if (part.isEmpty()) {
                continue;
            }

            if (builder.length() > 0) {
                builder.append(' ');
            }

            builder.append(part.substring(0, 1).toUpperCase(Locale.ROOT))
                    .append(part.substring(1));
        }

        return builder.toString();
    }
}






