package com.gtnhrts.ai;

import com.google.gson.JsonObject;
import com.gtnhrts.production.recipe.BrowserRecipes;
import com.gtnhrts.production.recipe.ChemicalBalance;
import com.gtnhrts.production.recipe.Refinery;
import com.gtnhrts.world.ChemicalSite;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;

import static com.gtnhrts.ai.AiToolExecutor.*;
import static com.gtnhrts.ai.WorkshopTools.*;

final class ProcessTools {
    private ProcessTools() {}

    static String execute(Minecraft mc,String name,JsonObject args) {
        return switch (name) {
            case "recipe_browser" -> lookup(args);
            case "process_balance" -> balance(args);
            default -> refinery(mc,args);
        };
    }

    private static String lookup(JsonObject args) {
        var index = BrowserRecipes.get();
        var goods = args.get("goods").getAsString();
        boolean uses = getBool(args,"uses",false);
        var formulas = uses ? index.using(goods) : index.making(goods);
        String machine = getString(args,"machine","");
        int offset = getInt(args,"offset",0), limit = getInt(args,"limit",16), count=0;
        var rows = new ArrayList<JsonObject>();
        for (int i=0;i<formulas.size();i++) {
            var formula = formulas.get(i);
            if (!machine.isEmpty() && !machine.equalsIgnoreCase(formula.machine())) continue;
            if (count++>=offset && rows.size()<limit)
                rows.add(row("recipe",i,"formula",formula,"circuit",formula.circuit(),"euPerTick",formula.power()));
        }
        return ok("version",BrowserRecipes.VERSION,"goods",goods,"uses",uses,"matches",count,
                "rows",rows,"nextOffset",offset+limit<count?offset+limit:null);
    }

    private static String balance(JsonObject a) {
        var runs = new ArrayList<ChemicalBalance.Run>();
        for (var step : array(a,"steps")) {
            var formulas = BrowserRecipes.get().making(step.get("goods").getAsString());
            int i = step.get("recipe").getAsInt();
            if (i>=formulas.size()) return errJson("请从 recipe_browser 选择产出配方");
            runs.add(new ChemicalBalance.Run(formulas.get(i),step.get("batches").getAsInt()));
        }
        var tanks = new ArrayList<ChemicalBalance.Tank>();
        for (var t : array(a,"tanks")) {
            int amount=t.get("amount").getAsInt(), capacity=t.get("capacity").getAsInt();
            if (amount>capacity || amount>0 && !t.has("fluid")) return errJson("请核对罐内流体、现有量和容量");
            tanks.add(new ChemicalBalance.Tank(AgentPlan.position(t.getAsJsonObject("pos")),getString(t,"fluid",null),amount,capacity));
        }
        var limits = ChemicalBalance.limits(runs.get(runs.size()-1).formula(),tanks);
        return ok("balance",ChemicalBalance.compute(runs),"exitLimits",limits);
    }

    private static String refinery(Minecraft mc,JsonObject a) {
        var site = ChemicalSite.inspect(mc);
        if (!a.has("plastic") && site.targetMb()<0) return errJson("本局未查到任务目标，请指定 plastic 毫桶数");
        var target = new Refinery.Goal(getInt(a,"fuel",0),getInt(a,"plastic",site.targetMb()),getInt(a,"lubricant",0));
        var options = Refinery.compare(target.plastic(),site.air(),site.oxygen());
        int route = getInt(a,"route",0);
        if (route>=options.size()) return errJson("请从本次聚乙烯路线中选择");
        var chosen = options.get(route);
        int batch = Math.toIntExact(chosen.recipe().needs(1).get(Refinery.ETHYLENE));
        var split = ChemicalBalance.split(site.ethylene(),Refinery.ETHYLENE,batch);
        var routes = Refinery.compare(target,chosen,getBool(a,"tower",false),getBool(a,"creosote",false));
        return ok("goal",target,"equipment",site.visit().stream().map(s -> s.pos).toList(),"observed",site.seen().size(),
                "ethylene",site.ethylene(),"product",site.product(),"split",split,"ethylenePerBatch",batch,
                "topUps",split.byTopUp().stream().map(t -> row("pos",t.pos(),"mb",t.extra(batch))).toList(),
                "availableMb",row("plastic",site.polymerStock(),"reactors",site.polymerInTanks(),"oxygen",site.oxygenStock(),"ethylene",site.ethyleneStock()),
                "cells",row("free",site.free(),"filling",site.charging(),"returned",site.returned(),"inTransit",site.moving(),
                        "oxygen",site.oxygen(),"air",site.air(),"recoverFirst",Math.min(site.returned(),Math.max(0,chosen.circulating()-site.free())),
                        "make",Math.max(0,chosen.circulating()-site.free()-site.returned()-site.moving())),
                "options",options,"selected",route,"refinery",routes.stream().map(r -> row("feed",r.feed(),"circuit",r.circuit(),
                        "crude",r.crude(),"start",r.balance().start(),"net",r.balance().net(),"returned",r.balance().returned(),
                        "ticks",r.balance().ticks(),"energy",r.balance().energy())).toList(),
                "limits",ChemicalBalance.limits(chosen.recipe(),site.product()));
    }
}
