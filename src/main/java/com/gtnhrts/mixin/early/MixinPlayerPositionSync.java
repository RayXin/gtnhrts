package com.gtnhrts.mixin.early;

import com.gtnhrts.features.survival.SupplyTrip;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** /home 可能传送到脚下。用服务端重新定位区分这种情况和仍在读秒。 */
@Mixin(NetHandlerPlayClient.class)
public abstract class MixinPlayerPositionSync implements SupplyTrip.PositionSync {
    @Unique private volatile int gtnhrts$positions;

    @Inject(method = "handlePlayerPosLook", at = @At("RETURN"))
    private void gtnhrts$positionReceived(S08PacketPlayerPosLook update, CallbackInfo ci) {
        gtnhrts$positions++;
    }

    @Override public int gtnhrts$positionsReceived() { return gtnhrts$positions; }
}
