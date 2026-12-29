package com.gtnhrts.production.recipe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

/** 来自指定版本 Recipe Browser 的配料表，供比较路线。实际下单只交给本机配方索引。 */
public final class BrowserRecipes {
    public static final String VERSION = "2.9.3-v7-ref8e048809b6";
    private static final String SITE = "https://dacurse.github.io/gtnh-recipe-browser/?version=" + VERSION;
    private static final String CIRCUIT = "i:gregtech:gt.integrated_circuit:";
    private final Map<String, String> fluids = new HashMap<>();
    // 一条配方只存一行。打开详情时再解析它的槽位，带多个副产物的配方共用原行。
    private final Map<String, List<String>> producers = new HashMap<>();
    private final Map<String, List<String>> uses = new HashMap<>();

    public record Part(String id, int amount, int chance) {
        public boolean consumed() { return amount > 0 && chance > 0; }
        public boolean fluid() { return id.startsWith("f:"); }
        public int circuit() { return id.startsWith(CIRCUIT) ? Integer.parseInt(id.substring(CIRCUIT.length())) : -1; }
        public String ore() { return id.startsWith("o:") ? id.substring(2) : ""; }

        /** 带具体 NBT 的浏览器物品没有可安全还原的本地栈。 */
        public ItemKey key() {
            if (fluid()) return ItemKey.fluid(id.substring(id.indexOf(':',2)+1));
            if (!id.startsWith("i:")) return null;
            var value = id.substring(2).split(":", -1);
            if (value.length != 3) return null;
            return ItemKey.of(value[0] + ":" + value[1], Integer.parseInt(value[2]));
        }

        public boolean accepts(ItemKey item) {
            var key = key();
            if (key == null) return !ore().isEmpty() && item.hasOreTag(ore());
            return item.matches(key) || cell(item) && item.meta == key.meta && item.registryId.startsWith(key.registryId+"#fluid=");
        }
    }

    public record Formula(String machine, int voltage, int amps, int ticks, List<Part> inputs, List<Part> outputs) {
        public int circuit() {
            for (var p : inputs) if (p.circuit() >= 0) return p.circuit();
            return -1;
        }
        public int yieldOf(String goods) {
            return outputs.stream().filter(p -> p.id.equals(goods) && p.chance == 10000).mapToInt(Part::amount).sum();
        }
        public long power() { return (long)voltage * amps; }
        public int cycles(String output, int requested) {
            int perBatch = yieldOf(output);
            return perBatch <= 0 || requested <= 0 ? 0 : 1+(requested-1)/perBatch;
        }

        public Map<String, Long> needs(long batches) {
            Map<String, Long> amounts = new LinkedHashMap<>();
            if (batches > 0) for (var part : inputs) {
                if (part.consumed()) amounts.merge(part.id, Math.multiplyExact(batches,part.amount), Math::addExact);
            }
            return amounts;
        }
    }

    private static final class Index {
        static final BrowserRecipes INSTANCE = new BrowserRecipes();
    }

    public static BrowserRecipes get() { return Index.INSTANCE; }

    private BrowserRecipes() {
        try (var input = BrowserRecipes.class.getResourceAsStream("/assets/gtnhrts/recipes/2.9.3.tsv.gz")) {
            if (input == null) throw new IOException("Missing recipe reference");
            try (var reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(input), StandardCharsets.UTF_8))) {
                if (!VERSION.equals(reader.readLine())) throw new IOException("Unexpected recipe dataset");
                for (String line; (line = reader.readLine()) != null; ) {
                    if (line.startsWith("F\t")) {
                        var id = line.substring(2);
                        fluids.put(id.substring(id.indexOf(':',2)+1), id);
                        continue;
                    }
                    int split = line.lastIndexOf('\t');
                    add(producers, line, split+1, line.length());
                    add(uses, line, line.lastIndexOf('\t',split-1)+1, split);
                }
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load GTNH recipe reference", error);
        }
    }

    private static void add(Map<String, List<String>> index, String line, int start, int end) {
        while (start < end) {
            int goods = line.indexOf('/',line.indexOf('/',start)+1)+1;
            int next = line.indexOf('\u001f',goods);
            if (next < 0 || next >= end) next = end;
            var matches = index.computeIfAbsent(line.substring(goods,next), k -> new ArrayList<>());
            if (matches.isEmpty() || matches.get(matches.size()-1) != line) matches.add(line);
            start = next+1;
        }
    }

    private static List<Part> slots(String values) {
        var result = new ArrayList<Part>();
        for (String part : values.split("\u001f")) {
            var fields = part.split("/",3);
            result.add(new Part(fields[2],Integer.parseInt(fields[0]),Integer.parseInt(fields[1])));
        }
        return List.copyOf(result);
    }

    private static Formula parse(String line) {
        var fields = line.split("\t");
        return new Formula(fields[0],Integer.parseInt(fields[1]),Integer.parseInt(fields[2]),Integer.parseInt(fields[3]),
                slots(fields[4]), slots(fields[5]));
    }

    public List<Formula> making(String id) {
        return producers.getOrDefault(id,List.of()).stream().map(BrowserRecipes::parse).toList();
    }

    public List<Formula> using(String id) {
        return uses.getOrDefault(id,List.of()).stream().map(BrowserRecipes::parse).toList();
    }

    private static boolean cell(ItemKey item) {
        // GT 单元的种类由损伤值决定，客户端键再带一份液体签名。
        return item.registryId.startsWith("gregtech:gt.metaitem.01#fluid=") && item.meta >= 30000 && item.meta < 31000
                || item.registryId.startsWith("gregtech:gt.metaitem.99#fluid=");
    }

    public String goods(ItemKey item) {
        if (item.isFluid()) return fluids.get(item.getFluidName());
        String key = cell(item) ? item.registryId.substring(0,item.registryId.indexOf('#')) : item.registryId;
        if (key.contains("#") || item.isSmelteryFluid() || !key.contains(":")) return null;
        return "i:" + key + ":" + (item.meta == ItemKey.WILDCARD_META ? 0 : item.meta);
    }

    public static URI quest(UUID id) {
        var encoded = new BigInteger(id.toString().replace("-",""),16).toString(36);
        return URI.create(SITE + "&page=quests&quest-version=2.9.3&quest=q" + encoded);
    }

    public URI link(ItemKey item) {
        String id = goods(item);
        if (id == null) return null;
        return URI.create(SITE + "&item=" + URLEncoder.encode(id,StandardCharsets.UTF_8).replace("+","%20") + "&view=recipes");
    }
}
