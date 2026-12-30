package com.gtnhrts.mixin.early;

import com.gtnhrts.navigation.command.BaritoneCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(GuiChat.class)
public abstract class MixinGuiChat {
    @Shadow protected GuiTextField inputField;
    @Shadow private List<String> field_146412_t;

    // Only a player's Enter runs navigation. RUN_COMMAND chat links never pass through this hook.
    @Inject(method = "keyTyped", at = @At("HEAD"), cancellable = true)
    private void gtnhrts$submit(char typed, int key, CallbackInfo ci) {
        if (key != Keyboard.KEY_RETURN && key != Keyboard.KEY_NUMPADENTER) return;
        String text = inputField.getText().trim();
        if (!BaritoneCommands.local(text)) return;
        ci.cancel();
        Minecraft mc = Minecraft.getMinecraft();
        mc.ingameGUI.getChatGUI().addToSentMessages(text);
        mc.displayGuiScreen(null);
        BaritoneCommands.get().submit(mc,text);
    }

    // Fill vanilla's cycling list locally before GuiChat can send a C14PacketTabComplete.
    @Inject(method = "func_146405_a", at = @At("HEAD"), cancellable = true)
    private void gtnhrts$complete(String left, String suffix, CallbackInfo ci) {
        if (!BaritoneCommands.local(inputField.getText())) return;
        ci.cancel();
        field_146412_t.addAll(BaritoneCommands.complete(left));
    }
}
