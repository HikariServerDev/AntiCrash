package net.minecraft.world.ticks;

import net.minecraft.core.BlockPos;

import java.util.List;

/** SavedTick has package access on early 1.18. Keep this factory on the test classpath only. */
public final class PendingTickFixture {
    private PendingTickFixture() {}

    public static LevelChunkTicks<String> queue() {
        return new LevelChunkTicks<>(
                List.of(new SavedTick<>("test", BlockPos.ZERO, 5, TickPriority.NORMAL)));
    }
}
