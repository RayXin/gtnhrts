package com.gtnhrts.production.recipe;

import com.gtnhrts.production.recipe.BrowserRecipes.Formula;
import com.gtnhrts.production.recipe.BrowserRecipes.Part;
import com.gtnhrts.world.BlockPos3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 每道工序先投料后回收。正数是最终结余，负数是循环中每轮还要外供的量。 */
public record ChemicalBalance(List<Run> sequence, Map<String,Long> start, Map<String,Long> net,
                              Map<String,Long> returned, long ticks, long energy) {
    public record Run(Formula formula, long batches) {
        public Run {
            if (formula == null || batches <= 0) throw new IllegalArgumentException("Invalid recipe count");
        }
    }
    public record Tank(BlockPos3 pos, String fluid, int amount, int capacity) {
        public Tank {
            if (amount < 0 || capacity < 0) throw new IllegalArgumentException("Invalid tank");
        }
        public int room() { return Math.max(0,capacity-amount); }
        public int extra(int batch) { return batch - amount%batch; }
        public int cycles(int batch) { return amount/batch; }
    }
    public record Split(int separate, int pooled, long total, List<Tank> byTopUp) {}
    public record Limit(Tank tank, long perBatch, long safeBatches, long ticksLeft) {}

    public static Split split(List<Tank> input, String fluid, int batch) {
        if (batch <= 0) throw new IllegalArgumentException("Batch size");
        long sum = 0;
        int separate = 0;
        var taps = new ArrayList<Tank>();
        for (var tank : input) {
            if (!fluid.equals(tank.fluid)) continue;
            sum += tank.amount;
            separate = Math.addExact(separate,tank.cycles(batch));
            if (tank.extra(batch) <= tank.room()) taps.add(tank);
        }
        taps.sort(Comparator.comparingInt((Tank t) -> t.extra(batch)).thenComparingInt(Tank::amount));
        return new Split(separate,Math.toIntExact(sum/batch),sum,List.copyOf(taps));
    }

    /** 不在不同出料口之间借槽。概率副产按可能的最大产量预留空间。 */
    public static List<Limit> limits(Formula formula, List<Tank> outputs) {
        var maximum = new LinkedHashMap<String,Long>();
        for (var p : formula.outputs()) if (p.fluid() && p.chance()>0 && p.amount()>0)
            maximum.merge(p.id(),(long)p.amount(),Math::addExact);
        var free = new ArrayList<>(outputs);
        var limits = new ArrayList<Limit>();
        for (var e : maximum.entrySet()) {
            var exact = free.stream().filter(t -> e.getKey().equals(t.fluid)).max(Comparator.comparingInt(Tank::room));
            var tank = exact.orElseGet(() -> free.stream().filter(t -> t.amount==0 && t.fluid==null)
                    .max(Comparator.comparingInt(Tank::room)).orElse(null));
            if (tank==null) tank = new Tank(null,e.getKey(),0,0);
            else free.remove(tank);
            long runs = tank.room()/e.getValue();
            limits.add(new Limit(new Tank(tank.pos,e.getKey(),tank.amount,tank.capacity),e.getValue(),runs,
                    Math.multiplyExact(runs,formula.ticks())));
        }
        limits.sort(Comparator.comparingLong(Limit::safeBatches));
        return List.copyOf(limits);
    }

    public static ChemicalBalance compute(List<Run> steps) {
        var start = new LinkedHashMap<String,Long>();
        var balance = new LinkedHashMap<String,Long>();
        var positive = new LinkedHashMap<String,Long>();
        long ticks = 0, energy = 0;
        for (var run : steps) {
            var f = run.formula;
            long elapsed = Math.multiplyExact(run.batches,f.ticks());
            ticks = Math.addExact(ticks,elapsed);
            energy = Math.addExact(energy,Math.multiplyExact(elapsed,f.power()));
            var take = f.needs(1);
            var returned = new LinkedHashMap<String,Long>();
            for (Part p : f.outputs()) if (p.chance()==10000 && p.amount()>0)
                returned.merge(p.id(),(long)p.amount(),Math::addExact);
            for (Part p : f.inputs()) if (!p.consumed() && p.circuit()<0) {
                long count = Math.max(1,p.amount());
                long required = count-balance.getOrDefault(p.id(),0L);
                if (required > 0) start.merge(p.id(),required,Math::max);
            }
            for (var e : take.entrySet()) {
                String id = e.getKey();
                long deficit = Math.max(0L,e.getValue()-returned.getOrDefault(id,0L));
                // 第一批的回收只能供第二批使用。
                long required = Math.addExact(e.getValue(),Math.multiplyExact(deficit,run.batches-1));
                long missing = Math.subtractExact(required,balance.getOrDefault(id,0L));
                if (missing > 0) start.merge(id,missing,Math::max);
                balance.merge(id,-Math.multiplyExact(e.getValue(),run.batches),Math::addExact);
            }
            for (var e : returned.entrySet()) {
                long n = Math.multiplyExact(run.batches,e.getValue());
                positive.merge(e.getKey(),n,Math::addExact);
                balance.merge(e.getKey(),n,Math::addExact);
            }
        }
        var recycled = new LinkedHashMap<String,Long>();
        positive.forEach((id,n) -> {
            long used = n-Math.max(0,balance.getOrDefault(id,0L));
            if (used>0) recycled.put(id,used);
        });
        balance.values().removeIf(n -> n==0);
        return new ChemicalBalance(List.copyOf(steps),Collections.unmodifiableMap(start),Collections.unmodifiableMap(balance),
                Collections.unmodifiableMap(recycled),ticks,energy);
    }

    public long missing(String id,long onHand) { return Math.max(0,start.getOrDefault(id,0L)-onHand); }
}
