package com.holdattack.mixin;

import com.holdattack.MinerFailsafe;
import com.holdattack.dojo.AutoDojo;
import com.holdattack.storage.StorageManager;
import com.metes.autoexperiments.features.shop.AutoSell;
import com.metes.autoexperiments.util.ItemUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public class FailsafePacketMixin {
    @Unique
    private Vec3 holdattack$prePos = null;
    @Unique
    private float holdattack$preYaw = 0.0f;
    @Unique
    private float holdattack$prePitch = 0.0f;
    @Unique
    private boolean holdattack$hadMovePre = false;

    @Unique
    private float holdattack$rotPreYaw = 0.0f;
    @Unique
    private float holdattack$rotPrePitch = 0.0f;
    @Unique
    private boolean holdattack$hadRotPre = false;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"))
    private void holdattack$beforeMovePlayer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            return;
        }
        LocalPlayer player = client.player;
        if (player != null) {
            this.holdattack$prePos = player.position();
            this.holdattack$preYaw = player.getYRot();
            this.holdattack$prePitch = player.getXRot();
            this.holdattack$hadMovePre = true;
        } else {
            this.holdattack$hadMovePre = false;
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void holdattack$afterMovePlayer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || !this.holdattack$hadMovePre) {
            return;
        }
        this.holdattack$hadMovePre = false;
        LocalPlayer player = client.player;
        if (player == null || this.holdattack$prePos == null) {
            return;
        }

        double dist = player.position().distanceTo(this.holdattack$prePos);
        double dYaw = Mth.wrapDegrees(player.getYRot() - this.holdattack$preYaw);
        double dPitch = player.getXRot() - this.holdattack$prePitch;
        double rotDelta = Math.hypot(dYaw, dPitch);

        MinerFailsafe.onServerMovePlayer(client, dist, rotDelta);
    }

    @Inject(method = "handleRotatePlayer", at = @At("HEAD"))
    private void holdattack$beforeRotatePlayer(ClientboundPlayerRotationPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            return;
        }
        LocalPlayer player = client.player;
        if (player != null) {
            this.holdattack$rotPreYaw = player.getYRot();
            this.holdattack$rotPrePitch = player.getXRot();
            this.holdattack$hadRotPre = true;
        } else {
            this.holdattack$hadRotPre = false;
        }
    }

    @Inject(method = "handleRotatePlayer", at = @At("TAIL"))
    private void holdattack$afterRotatePlayer(ClientboundPlayerRotationPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || !this.holdattack$hadRotPre) {
            return;
        }
        this.holdattack$hadRotPre = false;
        LocalPlayer player = client.player;
        if (player == null) {
            return;
        }

        double dYaw = Mth.wrapDegrees(player.getYRot() - this.holdattack$rotPreYaw);
        double dPitch = player.getXRot() - this.holdattack$rotPrePitch;
        double rotDelta = Math.hypot(dYaw, dPitch);

        MinerFailsafe.onServerRotatePlayer(client, rotDelta);
    }

    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void holdattack$onRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            return;
        }
        MinerFailsafe.onWorldOrLobbyChange(client, "Server/World transfer");
        AutoDojo.onWorldChange(client);
    }

    @Inject(method = "handleBlockUpdate", at = @At("TAIL"))
    private void holdattack$onBlockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || packet == null || packet.getPos() == null || packet.getBlockState() == null) {
            return;
        }
        AutoDojo.onBlockUpdate(packet.getPos(), packet.getBlockState());
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At("TAIL"))
    private void holdattack$onChunkBlocksUpdate(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || packet == null) {
            return;
        }
        packet.runUpdates(AutoDojo::onBlockUpdate);
    }

    @Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true)
    private void holdattack$onSendCommand(String command, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (StorageManager.interceptOutgoingCommand(client, command)) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerClose", at = @At("TAIL"))
    private void holdattack$onContainerClose(ClientboundContainerClosePacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            return;
        }
        StorageManager.onContainerClosedPacket(client);
    }

    @Inject(method = "handleSystemChat", at = @At("HEAD"))
    private void holdattack$onSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || packet == null || packet.overlay() || packet.content() == null) {
            return;
        }
        String text = packet.content().getString();
        MinerFailsafe.onSystemChat(client, text);
        AutoSell.INSTANCE.onChatReceived(ItemUtils.strip(text));
        AutoDojo.onChatMessage(text);
    }
}
