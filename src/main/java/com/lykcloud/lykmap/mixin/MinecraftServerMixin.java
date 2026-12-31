package com.lykcloud.lykmap.mixin;

import com.lykcloud.lykmap.LykMap;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    // 26.4.1 calls tickConnection directly in the empty-server branch, then
    // returns before Fabric's END_SERVER_TICK. Normal ticks go via tickChildren.
    @Inject(method = "tickServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;tickConnection()V", shift = At.Shift.AFTER),
            require = 0, allow = 1)
    private void lykmap$emptyServer(BooleanSupplier keepTicking, CallbackInfo ci) {
        LykMap.emptyServerTick((MinecraftServer)(Object)this);
    }
}
