package com.lykcloud.lykmap.mixin;

import com.lykcloud.lykmap.LykMap;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class LevelChunkMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void lykmap$changed(BlockPos pos, BlockState state, int flags,
                                CallbackInfoReturnable<BlockState> result) {
        if (result.getReturnValue() != null)
            LykMap.changed((LevelChunk)(Object)this, pos);
    }
}
