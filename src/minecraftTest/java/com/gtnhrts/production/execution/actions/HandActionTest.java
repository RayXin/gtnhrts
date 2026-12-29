package com.gtnhrts.production.execution.actions;

import com.gtnhrts.navigation.control.InputOverrideHandler;
import com.gtnhrts.world.BlockPos3;
import com.gtnhrts.world.StorageAccessConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.util.MovingObjectPosition;
import net.minecraftforge.common.util.ForgeDirection;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HandActionTest {
    @ParameterizedTest @ValueSource(strings={"late","lost","unchanged"})
    void requiresServerReplyForThisFaceAndAnObservedChange(String mode) {
        var mc=mock(Minecraft.class);
        var link=mock(NetHandlerPlayClient.class);
        when(mc.getNetHandler()).thenReturn(link);
        var player=mc.thePlayer=mock(EntityClientPlayerMP.class);
        var bag=player.inventory=new InventoryPlayer(player);
        player.openContainer=player.inventoryContainer=mock(Container.class);
        mc.playerController=mock(PlayerControllerMP.class);
        var world=mc.theWorld=mock(WorldClient.class);
        var p=new BlockPos3(2,64,9);
        when(world.blockExists(2,64,9)).thenReturn(true);
        var hit=mock(MovingObjectPosition.class);
        hit.sideHit=ForgeDirection.NORTH.ordinal();
        var aim=new InputOverrideHandler.AimHit(null,hit);
        var permissions=mock(StorageAccessConfig.class);
        when(permissions.allowsDirectTarget(world,p)).thenReturn(true);
        try (var storage=mockStatic(StorageAccessConfig.class);
             var input=mockStatic(InputOverrideHandler.class);
             var walk=mockConstruction(ApproachFace.class,(action,context)->{
                 when(action.tick(mc)).thenReturn(IExecutionStep.Status.DONE);
                 when(action.aim()).thenReturn(aim);
                 when(action.unchanged(mc)).thenReturn(mode.equals("unchanged"));
             })) {
            storage.when(StorageAccessConfig::get).thenReturn(permissions);
            var action=new HandAction(mc,p,ForgeDirection.NORTH,2,false,0,-1);
            assertEquals(IExecutionStep.Status.RUNNING,action.tick(mc));
            assertEquals(IExecutionStep.Status.RUNNING,action.tick(mc));
            BlockUseReceipt.blockChanged(link,2,64,9);
            BlockUseReceipt.blockChanged(link,2,64,10);
            for (int tick=0;tick<12;tick++) assertEquals(IExecutionStep.Status.RUNNING,action.tick(mc));
            if (!mode.equals("lost")) {
                BlockUseReceipt.blockChanged(link,2,64,9);
                BlockUseReceipt.blockChanged(link,2,64,8);
            }
            var result=IExecutionStep.Status.RUNNING;
            for (int tick=0;tick<80 && result==IExecutionStep.Status.RUNNING;tick++) result=action.tick(mc);
            assertEquals(mode.equals("late")?IExecutionStep.Status.DONE:IExecutionStep.Status.FAILED,result);
            assertEquals(0,bag.currentItem);
            input.verify(()->InputOverrideHandler.rightClickBlockWithSneak(mc,null,aim,false),times(1));
        }
    }
}
