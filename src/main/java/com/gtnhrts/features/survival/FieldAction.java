package com.gtnhrts.features.survival;

import com.gtnhrts.production.execution.actions.IExecutionStep;
import com.gtnhrts.world.BlockPos3;
import net.minecraft.client.Minecraft;

/** 暂停时丢弃短时输入和路径，保留作业进度。 */
public interface FieldAction extends IExecutionStep {
    WorkSupplies supplies();
    default String toolId() { return ""; }
    BlockPos3 focus();
    void pause(Minecraft mc);
    boolean betweenSteps();
    default boolean canPause() { return true; }
}
