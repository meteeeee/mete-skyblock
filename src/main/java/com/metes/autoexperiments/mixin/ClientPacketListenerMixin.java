package com.metes.autoexperiments.mixin;

import com.metes.autoexperiments.features.shop.AutoSell;
import com.metes.autoexperiments.util.ItemUtils;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
    @Inject(method = "handleSystemChat", at = @At("TAIL"))
    private void autoexperiments$onSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        if (packet != null && !packet.overlay() && packet.content() != null) {
            AutoSell.INSTANCE.onChatReceived(ItemUtils.strip(packet.content().getString()));
        }
    }
}
