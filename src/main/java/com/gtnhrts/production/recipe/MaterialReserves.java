package com.gtnhrts.production.recipe;

import com.google.gson.Gson;
import com.gtnhrts.GtnhRtsMod;
import com.gtnhrts.ai.LiveQuestBook;
import cpw.mods.fml.common.Loader;
import net.minecraft.client.Minecraft;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 预留影响自动消耗和临时卸货。任务检测、玩家取出和库存显示仍按实物计算。 */
public final class MaterialReserves {
    private static final MaterialReserves INSTANCE = new MaterialReserves();
    private static final UUID RUBBER = new UUID(0,496);
    public static MaterialReserves get() { return INSTANCE; }

    private static final class Preferences {
        boolean allowRawProcessing;
        Map<String,Integer> counts = new LinkedHashMap<>();
    }

    private File file;
    private Preferences preferences = new Preferences();
    private final Map<ItemKey,Integer> fixed = new LinkedHashMap<>();
    private final Map<UUID,Integer> watched = new LinkedHashMap<>();
    private List<LiveQuestBook.Requirement> pending = List.of();
    private int lastTick = -1;

    public void useWorld(File path) {
        if (Objects.equals(file,path)) return;
        file = path;
        watched.clear();
        fixed.clear();
        lastTick = -1;
        preferences = new Preferences();
        pending = List.of();
        if (path == null || !path.isFile()) return;
        try (var reader = Files.newBufferedReader(path.toPath())) {
            var saved = new Gson().fromJson(reader,Preferences.class);
            if (saved == null || saved.counts == null) throw new IllegalArgumentException();
            for (var e : saved.counts.entrySet()) {
                var key = ItemKey.fromCanonicalKey(e.getKey());
                if (key == null || !key.canonicalKey().equals(e.getKey()) || e.getValue() == null || e.getValue() < 1)
                    throw new IllegalArgumentException();
                fixed.put(key,e.getValue());
            }
            preferences = saved;
        } catch (IOException | RuntimeException ex) {
            fixed.clear();
            file = null;
            GtnhRtsMod.LOG.warn("Could not read material reserves {}",path,ex);
        }
    }

    public boolean lock(ItemKey key, int amount) {
        var copy = new Preferences();
        copy.allowRawProcessing = preferences.allowRawProcessing;
        copy.counts.putAll(preferences.counts);
        if (amount > 0) copy.counts.put(key.canonicalKey(),amount);
        else copy.counts.remove(key.canonicalKey());
        if (!SuccessfulRecipeRoutes.writeJson(file,copy,Preferences.class)) return false;
        preferences = copy;
        if (amount > 0) fixed.put(key,amount);
        else fixed.remove(key);
        return true;
    }

    public boolean protectOres(boolean value) {
        var copy = new Preferences();
        copy.allowRawProcessing = !value;
        copy.counts.putAll(preferences.counts);
        if (!SuccessfulRecipeRoutes.writeJson(file,copy,Preferences.class)) return false;
        preferences = copy;
        lastTick = -1;
        return true;
    }

    public boolean protectsOres() { return !preferences.allowRawProcessing; }
    public Map<ItemKey,Integer> fixed() { return Collections.unmodifiableMap(fixed); }
    public boolean watching(UUID id) { return watched.containsKey(id); }
    public void watch(UUID id, int group, boolean value) {
        if (value) watched.put(id,group);
        else watched.remove(id);
        lastTick = -1;
    }

    public List<LiveQuestBook.Requirement> pending(Minecraft mc) {
        if (mc == null || mc.thePlayer == null || !Loader.isModLoaded("betterquesting")) return List.of();
        if (mc.thePlayer.ticksExisted == lastTick) return pending;
        lastTick = mc.thePlayer.ticksExisted;
        var book = new LiveQuestBook(mc);
        var tasks = new LinkedHashMap<>(watched);
        if (protectsOres()) tasks.putIfAbsent(RUBBER,-1);
        var requirements = new ArrayList<LiveQuestBook.Requirement>();
        for (var e : tasks.entrySet()) {
            var q = book.find(e.getKey());
            if (q == null) continue;
            if (q.complete()) {
                watched.remove(q.id());
                continue;
            }
            var d = book.detail(q.id(),Map.of());
            for (var r : d.requirements()) {
                if (r.key() == null || r.optional() || r.kind() != LiveQuestBook.Kind.DETECT) continue;
                if (r.done() && !q.id().equals(RUBBER)) continue;
                if (d.alternative() && e.getValue() >= 0 && r.group() != e.getValue()) continue;
                if (!watched.containsKey(q.id()) && !isRaw(r.key())) continue;
                requirements.add(r);
            }
        }
        return pending = List.copyOf(requirements);
    }

    private static boolean isRaw(ItemKey key) {
        return key.registryId.startsWith("gregtech:gt.blockores") || key.oreTags.stream()
                .anyMatch(tag -> tag.startsWith("ore") || tag.startsWith("rawOre"))
                || key.registryId.equals("gregtech:gt.metaitem.03") && key.meta >= 5000 && key.meta < 6000;
    }

    public Map<ItemKey,Integer> available(Minecraft mc, Map<ItemKey,Integer> stock) {
        return subtract(stock,fixed,pending(mc));
    }

    static Map<ItemKey,Integer> subtract(Map<ItemKey,Integer> stock, Map<ItemKey,Integer> fixed,
                                        Collection<LiveQuestBook.Requirement> requirements) {
        var result = new LinkedHashMap<>(stock);
        // 检测只借用物品，手工保留和不同任务可以共用同一份库存。
        for (var r : requirements) {
            int left = r.amount();
            for (var e : stock.entrySet()) {
                if (!r.matches(e.getKey())) continue;
                int keep = Math.min(left,e.getValue());
                result.merge(e.getKey(),e.getValue()-keep,Math::min);
                left -= keep;
                if (left == 0) break;
            }
        }
        fixed.forEach((key,count) -> {
            int have = stock.getOrDefault(key,0);
            if (have > 0) result.merge(key,Math.max(0,have-count),Math::min);
        });
        result.values().removeIf(n -> n <= 0);
        return result;
    }
}
