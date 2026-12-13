package com.holdattack.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Invoker("startAttack")
    boolean invokeStartAttack();

    @Invoker("continueAttack")
    void invokeContinueAttack(boolean leftClick);

    @Invoker("pick")
    void invokePick(float partialTick);

    @Accessor("missTime")
    void setMissTime(int missTime);
}
