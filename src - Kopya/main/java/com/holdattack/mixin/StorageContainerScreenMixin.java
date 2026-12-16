package com.holdattack.mixin;

import com.holdattack.storage.StorageCache;
import com.holdattack.storage.StorageManager;
import com.holdattack.storage.StorageOverlayView;
import com.holdattack.storage.StoragePageSlot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
public abstract class StorageContainerScreenMixin extends Screen {
    @Unique
    private StorageOverlayView holdattack$storageView;
    @Unique
    private boolean holdattack$searchWidgetAdded = false;

    protected StorageContainerScreenMixin(Component title) {
        super(title);
    }

    @Unique
    private StorageOverlayView holdattack$getOrInitView() {
        if (this.holdattack$storageView == null) {
            this.holdattack$storageView = new StorageOverlayView();
        }
        if (!this.holdattack$searchWidgetAdded && this.font != null) {
            this.holdattack$searchWidgetAdded = true;
            this.addWidget(this.holdattack$storageView.ensureSearchBox(this.font));
        }
        return this.holdattack$storageView;
    }

    @Unique
    private void holdattack$syncSearchWidgetState(boolean active) {
        if (this.holdattack$storageView != null) {
            this.holdattack$storageView.setSearchActive(this, active);
        }
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void holdattack$onContainerInit(CallbackInfo ci) {
        this.holdattack$searchWidgetAdded = false;
        boolean active = ((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs);
        if (active) {
            this.holdattack$getOrInitView();
            this.holdattack$syncSearchWidgetState(true);
            StorageManager.onStorageScreenOpened(this.minecraft);
        } else {
            this.holdattack$syncSearchWidgetState(false);
        }
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void holdattack$extractStorageOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                                  float partialTick, CallbackInfo ci) {
        boolean active = ((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs);
        this.holdattack$syncSearchWidgetState(active);
        if (active) {
            ContainerScreen cs = (ContainerScreen) (Object) this;
            StorageManager.captureScreen(cs);
            StoragePageSlot activePage = StorageManager.getActivePage(cs);
            StorageOverlayView view = this.holdattack$getOrInitView();
            view.render(this, this.minecraft, graphics, mouseX, mouseY, partialTick,
                    activePage, activePage == null, cs.getMenu());
            ci.cancel();
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void holdattack$onMouseClicked(MouseButtonEvent event, boolean doubleClick,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs)) {
            StoragePageSlot activePage = StorageManager.getActivePage(cs);
            StorageOverlayView view = this.holdattack$getOrInitView();
            this.holdattack$syncSearchWidgetState(true);
            boolean handled = view.mouseClicked(this, this.minecraft, event, doubleClick,
                    activePage, activePage == null, cs.getMenu());
            cir.setReturnValue(handled);
        } else {
            this.holdattack$syncSearchWidgetState(false);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void holdattack$onMouseReleased(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs)) {
            cir.setReturnValue(this.holdattack$getOrInitView().mouseReleased(event));
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    private void holdattack$onMouseDragged(MouseButtonEvent event, double dx, double dy,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs)) {
            cir.setReturnValue(this.holdattack$getOrInitView().mouseDragged(event, dx, dy));
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void holdattack$onMouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs)) {
            cir.setReturnValue(this.holdattack$getOrInitView().mouseScrolled(mouseX, mouseY, scrollX, scrollY));
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void holdattack$onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (((Object) this) instanceof ContainerScreen cs && StorageManager.shouldReplace(cs)) {
            boolean handled = this.holdattack$getOrInitView().keyPressed(this, this.minecraft, event, cs.getMenu());
            cir.setReturnValue(handled);
        }
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void holdattack$onRemoved(CallbackInfo ci) {
        this.holdattack$syncSearchWidgetState(false);
        if (((Object) this) instanceof ContainerScreen cs) {
            StorageManager.captureScreen(cs);
            StorageCache.flushIfDirty(this.minecraft);
            if (!StorageManager.isNavigating()) {
                StorageOverlayView.resetScrollIfConfigured();
            }
        }
    }
}
