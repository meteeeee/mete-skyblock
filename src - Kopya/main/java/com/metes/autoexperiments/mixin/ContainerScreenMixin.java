package com.metes.autoexperiments.mixin;

import com.metes.autoexperiments.features.bazaar.BazaarPriceChecker;
import com.metes.autoexperiments.features.forge.AutoForge;
import com.metes.autoexperiments.features.shop.AutoSell;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ContainerScreen.class)
public class ContainerScreenMixin {
    @Inject(method = "extractBackground", at = @At("TAIL"))
    private void autoexperiments$onRenderBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        ContainerScreen cs = (ContainerScreen) (Object) this;
        BazaarPriceChecker.INSTANCE.onRenderBackground(cs, graphics, mouseX, mouseY, partialTick);
        AutoForge.INSTANCE.onRenderBackground(cs, graphics, mouseX, mouseY, partialTick);
        AutoSell.INSTANCE.onRenderBackground(cs, graphics, mouseX, mouseY, partialTick);
    }
}
