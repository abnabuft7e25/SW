package com.example.blackhole;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class BlackHoleRemoteItem extends Item {

    public BlackHoleRemoteItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS; // the server does the real work
        }
        if (!serverLevel.dimension().equals(Level.OVERWORLD)) {
            say(player, "The black hole only opens in the Overworld.");
            return InteractionResult.FAIL;
        }

        BlackHoleManager.StartResult result =
                BlackHoleManager.tryStart(serverLevel, findTarget(serverLevel, player));
        switch (result) {
            case STARTED -> say(player, "Black hole opening...");
            case ALREADY_ACTIVE -> {
                say(player, "A black hole is already active.");
                return InteractionResult.FAIL;
            }
            case ON_COOLDOWN -> {
                say(player, "Remote recharging: " + BlackHoleManager.cooldownSecondsLeft(serverLevel) + "s");
                return InteractionResult.FAIL;
            }
        }
        return InteractionResult.SUCCESS;
    }

    private static void say(Player player, String message) {
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.sendSystemMessage(Component.literal(message));
        }
    }

    private static BlockPos findTarget(ServerLevel level, Player player) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(200));
        BlockHitResult hit = level.clip(
                new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.BLOCK) {
            return hit.getBlockPos();
        }
        BlockPos ahead = BlockPos.containing(end.x, end.y, end.z);
        int ground = level.getHeight(Heightmap.Types.WORLD_SURFACE, ahead.getX(), ahead.getZ()) - 1;
        return new BlockPos(ahead.getX(), ground, ahead.getZ());
    }
}
