package com.example.blackhole;

import com.mojang.math.Transformation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class BlackHoleManager {

    public enum StartResult { STARTED, ALREADY_ACTIVE, ON_COOLDOWN }

    // ---------- Tuning: everything you might want to change is here ----------
    static final int CHUNK_COUNT = 50;           // chunks erased per black hole
    static final int SEARCH_RADIUS = 6;          // chunks scanned around the target to pick the nearest 50
    static final int COOLDOWN_TICKS = 20 * 60;   // time between uses (1 minute)
    static final int SKY_HEIGHT = 110;           // blocks above the target where the hole floats
    static final int CHARGE_TICKS = 25;          // hole grows in the sky
    static final int PULL_TICKS = 25;            // ground turns black, from the middle outward
    static final int DIG_DEPTH = 32;             // blocks erased below the surface
    static final int DIG_PER_TICK = 4000;        // blocks erased per tick (higher = faster, more lag)
    static final int MIN_Y_MARGIN = 5;           // never dig into the bedrock layers

    static final int OUTER_SEGMENTS = 48;        // accretion disk
    static final int INNER_SEGMENTS = 64;        // hot inner ring
    static final float OUTER_RADIUS = 22f;
    static final float INNER_RADIUS = 11f;
    static final float DISK_TILT = (float) Math.toRadians(-25);

    private static final int UPDATE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static Event active;
    private static long lastUseTick = -COOLDOWN_TICKS;

    private BlackHoleManager() {}

    public static StartResult tryStart(ServerLevel level, BlockPos target) {
        if (active != null) return StartResult.ALREADY_ACTIVE;
        if (cooldownTicksLeft(level) > 0) return StartResult.ON_COOLDOWN;
        lastUseTick = level.getGameTime();
        active = new Event(level, target);
        return StartResult.STARTED;
    }

    public static int cooldownSecondsLeft(ServerLevel level) {
        return (int) Math.ceil(cooldownTicksLeft(level) / 20.0);
    }

    private static long cooldownTicksLeft(ServerLevel level) {
        long elapsed = level.getGameTime() - lastUseTick;
        if (elapsed < 0) return 0; // a different world was loaded
        return Math.max(0, COOLDOWN_TICKS - elapsed);
    }

    public static void tick() {
        if (active != null && !active.tick()) {
            active = null;
        }
    }

    public static void reset() {
        if (active != null) {
            active.cleanup();
        }
        active = null;
        lastUseTick = -COOLDOWN_TICKS;
    }

    private static List<ChunkPos> pickChunks(ChunkPos center) {
        List<ChunkPos> chunks = new ArrayList<>();
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                chunks.add(new ChunkPos(center.x + dx, center.z + dz));
            }
        }
        chunks.sort(Comparator.comparingInt((ChunkPos p) ->
                (p.x - center.x) * (p.x - center.x) + (p.z - center.z) * (p.z - center.z)));
        return new ArrayList<>(chunks.subList(0, CHUNK_COUNT));
    }

    private static final class Event {
        private enum Phase { CHARGE, PULL, DIG }

        private final ServerLevel level;
        private final RandomSource random;
        private final int centerX;
        private final int centerZ;
        private final int skyY;
        private final double skyX;
        private final double skyZ;

        // Terrain columns, sorted from the middle outward
        private final int count;
        private final int pullPerTick;
        private final int[] colX;
        private final int[] colZ;
        private final int[] surfaceY;
        private final int[] floorY;
        private final int[] curY;

        // Sky visuals: display entities, rendered by the game itself
        private final Display.BlockDisplay core;
        private final Display.BlockDisplay[] outer;
        private final Display.BlockDisplay[] inner;

        private Phase phase = Phase.CHARGE;
        private int age = 0;
        private int cursor = 0;

        Event(ServerLevel level, BlockPos target) {
            this.level = level;
            this.random = level.getRandom();
            this.centerX = target.getX();
            this.centerZ = target.getZ();
            this.skyY = Math.min(level.getMaxY() - 16, target.getY() + SKY_HEIGHT);
            this.skyX = centerX + 0.5;
            this.skyZ = centerZ + 0.5;

            // 1) Collect every column in the nearest loaded chunks
            List<ChunkPos> chunks = pickChunks(new ChunkPos(target));
            int max = chunks.size() * 256;
            int[] xs = new int[max];
            int[] zs = new int[max];
            int[] tops = new int[max];
            int[] floors = new int[max];
            int minFloor = level.getMinY() + MIN_Y_MARGIN;
            int n = 0;
            for (ChunkPos chunk : chunks) {
                if (!level.hasChunk(chunk.x, chunk.z)) continue; // skip unloaded chunks
                for (int dx = 0; dx < 16; dx++) {
                    for (int dz = 0; dz < 16; dz++) {
                        int x = chunk.getMinBlockX() + dx;
                        int z = chunk.getMinBlockZ() + dz;
                        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                        xs[n] = x;
                        zs[n] = z;
                        tops[n] = top;
                        floors[n] = Math.max(minFloor, top - DIG_DEPTH);
                        n++;
                    }
                }
            }

            // 2) Sort by distance from the target so the erasure spreads outward from the middle
            long[] keys = new long[n];
            for (int i = 0; i < n; i++) {
                long dx = xs[i] - centerX;
                long dz = zs[i] - centerZ;
                keys[i] = ((dx * dx + dz * dz) << 20) | i;
            }
            Arrays.sort(keys);

            this.count = n;
            this.pullPerTick = Math.max(1, (n + PULL_TICKS - 1) / PULL_TICKS);
            this.colX = new int[n];
            this.colZ = new int[n];
            this.surfaceY = new int[n];
            this.floorY = new int[n];
            this.curY = new int[n];
            for (int k = 0; k < n; k++) {
                int i = (int) (keys[k] & 0xFFFFF);
                colX[k] = xs[i];
                colZ[k] = zs[i];
                surfaceY[k] = tops[i];
                floorY[k] = floors[i];
                curY[k] = tops[i];
            }

            // 3) Build the black hole in the sky
            this.core = spawn(Blocks.BLACK_CONCRETE.defaultBlockState());
            this.outer = new Display.BlockDisplay[OUTER_SEGMENTS];
            for (int i = 0; i < OUTER_SEGMENTS; i++) {
                outer[i] = spawn(Blocks.SHROOMLIGHT.defaultBlockState());
            }
            this.inner = new Display.BlockDisplay[INNER_SEGMENTS];
            for (int i = 0; i < INNER_SEGMENTS; i++) {
                inner[i] = spawn(Blocks.GLOWSTONE.defaultBlockState());
            }
            updateVisuals();

            level.playSound(null, skyX, skyY, skyZ, SoundEvents.PORTAL_TRAVEL, SoundSource.WEATHER, 4f, 0.5f);
        }

        private Display.BlockDisplay spawn(BlockState state) {
            Display.BlockDisplay display = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, level);
            display.setBlockState(state);
            display.setPos(skyX, skyY, skyZ);
            display.setNoGravity(true);
            display.setBrightnessOverride(new Display.Brightness(15, 15));
            display.setTransformationInterpolationDuration(1);
            level.addFreshEntity(display);
            return display;
        }

        /** Advances the event by one tick. Returns false once it has finished. */
        boolean tick() {
            age++;
            updateVisuals();

            switch (phase) {
                case CHARGE -> {
                    level.sendParticles(ParticleTypes.PORTAL, skyX, skyY, skyZ, 24, 9, 5, 9, 0.8);
                    if (age >= CHARGE_TICKS) {
                        phase = Phase.PULL;
                    }
                }
                case PULL -> {
                    int end = Math.min(count, cursor + pullPerTick);
                    for (; cursor < end; cursor++) {
                        level.setBlock(new BlockPos(colX[cursor], surfaceY[cursor], colZ[cursor]),
                                Blocks.BLACK_CONCRETE.defaultBlockState(), UPDATE_FLAGS);
                    }
                    suckParticles(12);
                    if (cursor >= count) {
                        phase = Phase.DIG;
                        cursor = 0;
                    }
                }
                case DIG -> {
                    int budget = DIG_PER_TICK;
                    while (cursor < count && budget > 0) {
                        if (curY[cursor] > floorY[cursor]) {
                            level.setBlock(new BlockPos(colX[cursor], curY[cursor], colZ[cursor]),
                                    Blocks.AIR.defaultBlockState(), UPDATE_FLAGS);
                            curY[cursor]--;
                            budget--;
                        } else {
                            cursor++;
                        }
                    }
                    suckParticles(12);
                    if (age % 40 == 0) {
                        showProgress();
                    }
                    if (cursor >= count) {
                        finish();
                        return false;
                    }
                }
            }
            return true;
        }

        /** Particles that stream up from the ground already taken into the hole. */
        private void suckParticles(int amount) {
            if (cursor <= 0) return;
            for (int n = 0; n < amount; n++) {
                int k = random.nextInt(cursor);
                double x = colX[k] + 0.5;
                double y = curY[k] + 1.0;
                double z = colZ[k] + 0.5;
                double dx = skyX - x;
                double dy = skyY - y;
                double dz = skyZ - z;
                double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                level.sendParticles(ParticleTypes.REVERSE_PORTAL, x, y, z, 0,
                        dx / len, dy / len, dz / len, 0.6);
            }
        }

        private void showProgress() {
            int percent = (int) (100L * cursor / Math.max(1, count));
            Component text = Component.literal("Black hole erasing: " + percent + "%");
            for (ServerPlayer player : level.players()) {
                player.displayClientMessage(text, true);
            }
        }

        private void updateVisuals() {
            float grow = Math.max(0.01f, Math.min(1f, age / (float) CHARGE_TICKS));

            float coreSize = 10f * grow;
            core.setTransformation(new Transformation(
                    new Vector3f(),
                    new Quaternionf().rotateX(0.35f).rotateY(age * 0.05f),
                    new Vector3f(coreSize, coreSize, coreSize),
                    new Quaternionf()));

            placeRing(outer, OUTER_RADIUS * grow, age * 0.10f, 1.6f * grow, 0.45f * grow);
            placeRing(inner, INNER_RADIUS * grow, -age * 0.16f, 0.9f * grow, 0.35f * grow);
        }

        /** Lays segments around a circle, tangent to it, tilted into a disk. */
        private static void placeRing(Display.BlockDisplay[] ring, float radius, float spin,
                                      float width, float height) {
            int n = ring.length;
            float segmentLength = (float) (2 * Math.PI * radius / n) * 1.3f;
            for (int i = 0; i < n; i++) {
                float angle = (float) (2 * Math.PI * i / n) + spin;
                Vector3f position = new Vector3f(
                        (float) Math.cos(angle) * radius, 0f, (float) Math.sin(angle) * radius)
                        .rotateX(DISK_TILT);
                Quaternionf orientation = new Quaternionf().rotateX(DISK_TILT).rotateY(-angle);
                ring[i].setTransformation(new Transformation(
                        position, orientation,
                        new Vector3f(width, height, segmentLength),
                        new Quaternionf()));
            }
        }

        private void finish() {
            cleanup();
            for (ServerPlayer player : level.players()) {
                player.sendSystemMessage(Component.literal(
                        "Black hole collapsed. " + CHUNK_COUNT + " chunks erased."));
            }
            level.playSound(null, skyX, skyY, skyZ, SoundEvents.GENERIC_EXPLODE, SoundSource.WEATHER, 4f, 0.6f);
        }

        void cleanup() {
            core.discard();
            for (Display.BlockDisplay d : outer) d.discard();
            for (Display.BlockDisplay d : inner) d.discard();
        }
    }
}
