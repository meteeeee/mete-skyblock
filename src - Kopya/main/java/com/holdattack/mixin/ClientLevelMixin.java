package com.holdattack.mixin;

import com.holdattack.AutoMiner;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public class ClientLevelMixin {
    @Inject(method = "destroyBlockProgress", at = @At("HEAD"))
    private void holdattack$onDestroyBlockProgress(int breakerId, BlockPos pos, int progress, CallbackInfo ci) {
        if (progress >= 0 && progress < 10) {
            AutoMiner.notifyBreakProgress(pos, progress);
        }
    }
}
