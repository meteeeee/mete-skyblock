package com.holdattack.mixin;

import com.holdattack.AutoCombat;
import com.holdattack.AutoMiner;
import com.holdattack.HoldAttackClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftClientMixin {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void holdattack$onFrameTick(boolean renderLevel, CallbackInfo ci) {
        if (renderLevel) {
            HoldAttackClient.onFrame((Minecraft) (Object) this);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void holdattack$clearChatMissTime(CallbackInfo ci) {
        if (AutoMiner.shouldClearMissTime() || AutoCombat.shouldClearMissTime()) {
            ((MinecraftAccessor) this).setMissTime(0);
        }
    }

    @Inject(method = "pauseIfInactive", at = @At("HEAD"), cancellable = true)
    private void holdattack$preventPauseWhenMining(CallbackInfo ci) {
        if (AutoMiner.shouldPreventUnfocusPause()) {
            ci.cancel();
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void holdattack$skipVanillaContinueWhenDirectMining(boolean leftClick, CallbackInfo ci) {
        if (AutoMiner.isDirectMiningThroughBlock()) {
            ci.cancel();
        }
    }

    @ModifyVariable(method = "continueAttack", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private boolean holdattack$keepMiningWhenUnfocused(boolean leftClick) {
        return leftClick || AutoMiner.isHoldingAttackKey();
    }
}
