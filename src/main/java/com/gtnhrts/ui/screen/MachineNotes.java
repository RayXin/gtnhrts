package com.gtnhrts.ui.screen;

import com.gtnhrts.building.projection.BlueprintCover;
import com.gtnhrts.production.recipe.ItemKey;
import com.gtnhrts.world.MachineSurvey;
import com.gtnhrts.world.MachineSurvey.Settings;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.gtnhrts.client.RtsI18n.zhEn;

final class MachineNotes {
    private MachineNotes() {}

    static String circuit(int value) {
        return value <= 0 ? zhEn("无电路", "No circuit") : zhEn("电路 ", "Circuit ") + value;
    }

    static String side(ForgeDirection direction) {
        return switch (direction) {
            case DOWN -> zhEn("下","Down");
            case UP -> zhEn("上","Up");
            case NORTH -> zhEn("北","North");
            case SOUTH -> zhEn("南","South");
            case WEST -> zhEn("西","West");
            case EAST -> zhEn("东","East");
            default -> "–";
        };
    }

    static String face(Settings settings) {
        return zhEn("正面朝", "Front ") + side(settings.front())
                + zhEn(" · 输出朝", " · Output ") + side(settings.setup().outputFacing);
    }

    private static String flag(Boolean enabled) {
        return enabled == null ? "–" : enabled ? zhEn("开", "On") : zhEn("关", "Off");
    }

    static String switches(Settings settings) {
        var setup = settings.setup();
        var parts = new ArrayList<String>();
        parts.add(zhEn("物品输出 ", "Items ") + flag(setup.items));
        parts.add(zhEn("流体输出 ", "Fluids ") + flag(setup.fluids));
        if (setup.working != null) parts.add(zhEn("运行 ", "Enabled ") + flag(setup.working));
        if (setup.muffled != null) parts.add(zhEn("消音 ", "Muffled ") + flag(setup.muffled));
        return String.join(" · ",parts);
    }

    static String cover(BlueprintCover cover) {
        var tag = cover.config;
        var parts = new ArrayList<String>();
        parts.add(side(cover.side) + " · " + cover.key.displayName);
        if (!tag.getString("item").isBlank()) {
            var key = ItemKey.of(tag.getString("item"), tag.getInteger("meta"));
            var stack = com.gtnhrts.production.recipe.ItemKeyAdapter.toStack(key);
            if (stack != null) parts.add(stack.getDisplayName());
        }
        var fluid = net.minecraftforge.fluids.FluidRegistry.getFluidStack(tag.getString("fluid"),1);
        if (fluid != null) parts.add(fluid.getLocalizedName());
        if (tag.hasKey("internal")) parts.add((tag.getBoolean("export") ? zhEn("输出","Export") : zhEn("输入","Import"))
                + " " + slot(tag.getInteger("internal")) + " ⇄ " + slot(tag.getInteger("external")));
        for (String field : List.of("filter", "direction", "block", "condition", "mode")) {
            var value = tag.getString(field);
            if (!value.isEmpty()) parts.add(value.replace('_',' ').toLowerCase(java.util.Locale.ROOT));
        }
        if (tag.hasKey("safe")) parts.add(zhEn("安全模式 ", "Safe ") + flag(tag.getBoolean("safe")));
        if (tag.hasKey("tick")) parts.add("+" + tag.getInteger("tick") + " t");
        return String.join(" · ",parts);
    }

    private static String slot(int slot) { return slot < 0 ? zhEn("任意", "Any") : "#" + slot; }

    static List<String> differences(Settings from, Settings to) {
        var lines = new ArrayList<String>();
        var a = from.setup();
        var b = to.setup();
        if (a.circuit != b.circuit) lines.add(circuit(a.circuit) + " → " + circuit(b.circuit));
        if (from.front() != to.front() || a.outputFacing != b.outputFacing) lines.add(face(from) + " → " + face(to));
        if (a.items != b.items || a.fluids != b.fluids || !Objects.equals(a.working,b.working)
                || !Objects.equals(a.muffled,b.muffled)) lines.add(switches(from) + " → " + switches(to));
        if (!MachineSurvey.sameCovers(from,to)) lines.add(zhEn("覆盖板型号或位置不同", "Cover layouts differ"));
        else for (var cover : a.covers) {
            var next = b.covers.stream().filter(c -> c.side == cover.side).findFirst().orElseThrow();
            if (!cover.config.equals(next.config)) lines.add(cover(cover) + " → " + cover(next));
        }
        return lines;
    }
}
