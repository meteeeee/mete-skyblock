package com.metes.autoexperiments.mixin;

import com.metes.autoexperiments.features.autoexperiments.AutoChromanotron;
import com.metes.autoexperiments.features.autoexperiments.AutoSequencer;
import com.metes.autoexperiments.features.bazaar.BazaarPriceChecker;
import com.metes.autoexperiments.features.forge.AutoForge;
import com.metes.autoexperiments.features.shop.AutoSell;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin {
    @Inject(method = "init", at = @At("TAIL"))
    private void autoexperiments$onInit(CallbackInfo ci) {
        if ((Object) this instanceof ContainerScreen cs) {
            AutoSequencer.INSTANCE.onScreenOpen(cs);
            AutoChromanotron.INSTANCE.onScreenOpen(cs);
            BazaarPriceChecker.INSTANCE.onInitScreen(cs);
            AutoForge.INSTANCE.onInitScreen(cs);
            AutoSell.INSTANCE.onInitScreen(cs);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void autoexperiments$onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ContainerScreen cs) {
            if (BazaarPriceChecker.INSTANCE.handleKeyPressed(cs, event)) {
                cir.setReturnValue(true);
            }
        }
    }
}
