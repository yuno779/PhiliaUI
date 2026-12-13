package com.github.bunnyi116.malilibui.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.widgets.WidgetDropDownList;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.render.GuiContext;
import com.github.bunnyi116.malilibui.gui.ConfigScreenManager;

/**
 * 重制的入口：挂钩 malilib 的 {@link GuiBase}，
 * 使所有 masa 配置界面（均继承 {@code GuiConfigsBase}）都会被重新排布与绘制。
 */
@Mixin(GuiBase.class)
public abstract class GuiBaseMixin {
    // 1.21.11 与 26.x 的渲染入口方法名不同（render / extractRenderState），
    // 但 initGui 与 drawHoveredWidget 的签名一致，因此把公共逻辑挂在这两个
    // 方法上，避免在根节点的未预处理源码里留下版本分支。
    @Inject(method = "initGui", at = @At("TAIL"))
    private void malilibui$afterInitGui(CallbackInfo ci) {
        ConfigScreenManager.ensureLayout((GuiBase) (Object) this);
    }

    /**
     * 通用拦截：所有 hovered widget 的 postRenderHovered 都经由
     * {@code GuiBase.drawHoveredWidget} 调用。很多 mod 的下拉框（如显示“无”的
     * 快捷键筛选框）会在其中再画一遍原生样式，盖在我们的主题渲染上、与其它
     * 主题化下拉框重叠。这里对所有 {@link WidgetDropDownList} 子类统一跳过
     * 这次原生 hover 绘制，无需逐个 mod 适配。
     *
     * <p>展开态的面板由 {@link #malilibui$afterDrawHoveredWidget} 里单独重绘的
     * switcher 和 DropdownRenderer 负责，因此跳过不会丢失展开列表。</p>
     */
//#if MC>=260400
//$$    @Redirect(method = "drawHoveredWidget",
//$$            at = @At(value = "INVOKE",
//$$                    target = "Lfi/dy/masa/malilib/gui/widgets/WidgetBase;postRenderHovered(Lfi/dy/masa/malilib/render/GuiContext;Z)V"))
//$$    private void malilibui$skipDropdownHoverRender(WidgetBase widget, GuiContext ctx, boolean selected) {
//$$        if (widget instanceof WidgetDropDownList<?> dropdown
//$$                && ConfigScreenManager.shouldStyleDropdown(dropdown)) {
//$$            return;
//$$        }
//$$        widget.postRenderHovered(ctx, selected);
//$$    }
//$$
//$$    @Inject(method = "drawHoveredWidget", at = @At("TAIL"))
//$$    private void malilibui$afterDrawHoveredWidget(GuiContext ctx, CallbackInfo ci) {
//$$        GuiBase screen = (GuiBase) (Object) this;
//$$
//$$        if (!ConfigScreenManager.hasLayout(screen)) {
//$$            return;
//$$        }
//$$
//$$        // MaLiLib 0.31.0 起鼠标坐标从 GuiContext 获取。
//$$        ConfigScreenManager.drawModSwitcherMenu(ctx, screen, ctx.mouseX(), ctx.mouseY());
//$$    }
//#else
    @Redirect(method = "drawHoveredWidget",
            at = @At(value = "INVOKE",
                    target = "Lfi/dy/masa/malilib/gui/widgets/WidgetBase;postRenderHovered(Lfi/dy/masa/malilib/render/GuiContext;IIZ)V"))
    private void malilibui$skipDropdownHoverRender(WidgetBase widget, GuiContext ctx, int mouseX,
                                                   int mouseY, boolean selected) {
        if (widget instanceof WidgetDropDownList<?> dropdown
                && ConfigScreenManager.shouldStyleDropdown(dropdown)) {
            return;
        }
        widget.postRenderHovered(ctx, mouseX, mouseY, selected);
    }

    @Inject(method = "drawHoveredWidget", at = @At("TAIL"))
    private void malilibui$afterDrawHoveredWidget(GuiContext ctx, int mouseX, int mouseY, CallbackInfo ci) {
        GuiBase screen = (GuiBase) (Object) this;

        if (!ConfigScreenManager.hasLayout(screen)) {
            return;
        }

        // Philia UI 自绘切换菜单在所有控件之后绘制，收起态按钮与展开态列表
        // 都浮在工作区内容之上，不会被选项列表覆盖。
        ConfigScreenManager.drawModSwitcherMenu(ctx, screen, mouseX, mouseY);
    }
//#endif

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void malilibui$mouseDragged(net.minecraft.client.input.MouseButtonEvent click, double dragX, double dragY,
                                        org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (ConfigScreenManager.onTreeScrollbarDrag((GuiBase) (Object) this, dragY)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void malilibui$mouseClicked(net.minecraft.client.input.MouseButtonEvent click, boolean doubleClick,
                                        org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        // 顶栏强制退出叉号：点击后直接回到游戏，不经过父界面栈。
        if (ConfigScreenManager.onCloseButtonClick((GuiBase) (Object) this, click.x(), click.y())) {
            cir.setReturnValue(true);
            return;
        }

        // Philia UI 自绘切换菜单最高优先级：展开时独占点击，杜绝穿透到工作区。
        if (ConfigScreenManager.onModSwitcherClick((GuiBase) (Object) this, click, doubleClick)) {
            cir.setReturnValue(true);
            return;
        }

        // 编辑框其次，避免抢走输入焦点。
        if (ConfigScreenManager.onSearchClick((GuiBase) (Object) this, click.x(), click.y())) {
            cir.setReturnValue(true);
            return;
        }

        ConfigScreenManager.onSearchBlur((GuiBase) (Object) this);

        ConfigScreenManager.onNativeTabClick((GuiBase) (Object) this, click.x(), click.y());

        if (ConfigScreenManager.onTreeScrollbarClick((GuiBase) (Object) this, click.x(), click.y())) {
            cir.setReturnValue(true);
            return;
        }

        if (ConfigScreenManager.onTreeClick((GuiBase) (Object) this, click.x(), click.y(), click.button())) {
            cir.setReturnValue(true);
        }
    }

    /**
     * MaLiLib 在释放阶段才把点击真正分发给配置项（见 GuiBase.onMouseReleased）。
     * 若菜单消费了本次按下，其对应的释放也必须吞掉，否则松手时仍会穿透到
     * 工作区、误选 / 误改配置项。
     */
    @Inject(method = "onMouseReleased", at = @At("HEAD"), cancellable = true)
    private void malilibui$onMouseReleased(net.minecraft.client.input.MouseButtonEvent click,
                                           org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (ConfigScreenManager.onModSwitcherReleased((GuiBase) (Object) this)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void malilibui$mouseScrolled(double mouseX, double mouseY, double horizontal,
                                         double vertical, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (ConfigScreenManager.onModSwitcherScroll((GuiBase) (Object) this, mouseX, mouseY, horizontal, vertical)) {
            cir.setReturnValue(true);
            return;
        }

        if (ConfigScreenManager.onTreeScroll((GuiBase) (Object) this, mouseX, mouseY, vertical)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void malilibui$searchChar(net.minecraft.client.input.CharacterEvent input,
                                      org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        // 快捷键监听中：字符也应交给 MaLiLib 的按钮处理，不能被搜索框吃掉。
        if (ConfigScreenManager.isKeybindListening((GuiBase) (Object) this)) {
            return;
        }
        if (ConfigScreenManager.onSearchChar((GuiBase) (Object) this, input.codepoint())) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void malilibui$searchKey(net.minecraft.client.input.KeyEvent input,
                                     org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        // 快捷键监听中（设置了某个热键按钮、等待按键）：ESC 必须交给 MaLiLib
        // 的 ConfigButtonKeybind.onKeyPressed 清空按键，这里不能消费或直接关界面。
        if (ConfigScreenManager.isKeybindListening((GuiBase) (Object) this)) {
            return;
        }
        if (ConfigScreenManager.onSearchKey((GuiBase) (Object) this, input.key())) {
            cir.setReturnValue(true);
        }
    }

//#if MC>=260400
//$$    @Inject(method = "drawScreenBackground", at = @At("HEAD"), cancellable = true)
//$$    private void malilibui$drawScreenBackground(GuiContext ctx, CallbackInfo ci) {
//$$        GuiBase screen = (GuiBase) (Object) this;
//$$        ConfigScreenManager.ensureLayout(screen);
//$$
//$$        if (ConfigScreenManager.hasLayout(screen)) {
//$$            ConfigScreenManager.drawBackground(screen, ctx, ctx.mouseX(), ctx.mouseY());
//$$            ci.cancel();
//$$        }
//$$    }
//$$
//$$    @Inject(method = "drawTitle", at = @At("HEAD"), cancellable = true)
//$$    private void malilibui$drawTitle(GuiContext ctx, CallbackInfo ci) {
//$$        if (ConfigScreenManager.hasLayout((GuiBase) (Object) this)) {
//$$            ci.cancel();
//$$        }
//$$    }
//$$
//$$    @Redirect(method = "drawButtons",
//$$            at = @At(value = "INVOKE",
//$$                    target = "Lfi/dy/masa/malilib/gui/widgets/WidgetBase;" +
//$$                            "render(Lfi/dy/masa/malilib/render/GuiContext;Z)V"))
//$$    private void malilibui$renderButton(WidgetBase button, GuiContext ctx, boolean selected) {
//$$        GuiBase screen = (GuiBase) (Object) this;
//$$
//$$        if (button instanceof ButtonBase buttonBase
//$$                && ConfigScreenManager.isNavButton(screen, buttonBase)
//$$                && ConfigScreenManager.drawNavButton(screen, buttonBase, ctx, ctx.mouseX(), ctx.mouseY())) {
//$$            return;
//$$        }
//$$
//$$        button.render(ctx, selected);
//$$    }
//#else
    @Inject(method = "drawScreenBackground", at = @At("HEAD"), cancellable = true)
    private void malilibui$drawScreenBackground(GuiContext ctx, int mouseX, int mouseY, CallbackInfo ci) {
        GuiBase screen = (GuiBase) (Object) this;
        ConfigScreenManager.ensureLayout(screen);

        if (ConfigScreenManager.hasLayout(screen)) {
            ConfigScreenManager.drawBackground(screen, ctx, mouseX, mouseY);
            ci.cancel();
        }
    }

    @Inject(method = "drawTitle", at = @At("HEAD"), cancellable = true)
    private void malilibui$drawTitle(GuiContext ctx, int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        if (ConfigScreenManager.hasLayout((GuiBase) (Object) this)) {
            ci.cancel();
        }
    }

    @Redirect(method = "drawButtons",
            at = @At(value = "INVOKE",
                    target = "Lfi/dy/masa/malilib/gui/button/ButtonBase;" +
                            "render(Lfi/dy/masa/malilib/render/GuiContext;IIZ)V"))
    private void malilibui$renderButton(ButtonBase button, GuiContext ctx, int mouseX, int mouseY, boolean selected) {
        GuiBase screen = (GuiBase) (Object) this;

        if (ConfigScreenManager.isNavButton(screen, button) &&
                ConfigScreenManager.drawNavButton(screen, button, ctx, mouseX, mouseY)) {
            return;
        }

        button.render(ctx, mouseX, mouseY, selected);
    }
//#endif
}
