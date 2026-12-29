package com.gtnhrts.ai;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** 只展开本轮需要的前置。能否开工始终取任务书的解锁状态。 */
public record QuestRoute(List<Node> steps, Map<UUID, UUID> branches, Set<UUID> blocked) {
    public enum Gate { ALL, ANY, MANUAL }

    public record Node(UUID id, List<UUID> requires, Gate gate, boolean done, boolean ready, boolean automatic) {}

    public UUID next(Set<UUID> deferred) {
        return steps.stream().filter(n -> n.ready && !deferred.contains(n.id))
                .min(Comparator.comparing(n -> !n.automatic)).map(Node::id).orElse(null);
    }

    public static QuestRoute plan(Collection<UUID> targets, Map<UUID, UUID> choices, Function<UUID, Node> source) {
        var route = new Builder(source, choices);
        var all = new Branch();
        for (var target : targets) all.add(route.expand(target));
        var ordered = new ArrayList<>(all.nodes.values());
        ordered.sort(Comparator.comparing((Node n) -> !n.ready).thenComparing(n -> n.ready && !n.automatic));
        return new QuestRoute(List.copyOf(ordered), Map.copyOf(all.chosen), Set.copyOf(all.blocked));
    }

    private static final class Branch {
        final Map<UUID, Node> nodes = new LinkedHashMap<>();
        final Map<UUID, UUID> chosen = new HashMap<>();
        final Set<UUID> blocked = new HashSet<>();

        void add(Branch other) {
            nodes.putAll(other.nodes);
            chosen.putAll(other.chosen);
            blocked.addAll(other.blocked);
        }

        boolean shorterThan(Branch other) {
            if (other == null) return true;
            if (blocked.isEmpty() != other.blocked.isEmpty()) return blocked.isEmpty();
            return nodes.size() < other.nodes.size();
        }
    }

    private static final class Builder {
        final Function<UUID, Node> source;
        final Map<UUID, UUID> choices;
        final Map<UUID, Branch> solved = new HashMap<>();
        final Set<UUID> visiting = new HashSet<>();

        Builder(Function<UUID, Node> source, Map<UUID, UUID> choices) {
            this.source = source;
            this.choices = choices;
        }

        Branch expand(UUID id) {
            var cached = solved.get(id);
            if (cached != null) return cached;
            var out = new Branch();
            var n = source.apply(id);
            if (n == null || !visiting.add(id)) {
                out.blocked.add(id);
                return out;
            }
            if (!n.done) {
                if (!n.ready) {
                    if (n.gate == Gate.MANUAL || n.requires.isEmpty()) {
                        out.blocked.add(id);
                    } else if (n.gate == Gate.ANY) {
                        Branch best = null;
                        var forced = choices.get(id);
                        for (UUID option : n.requires) {
                            if (forced != null && !forced.equals(option)) continue;
                            var candidate = expand(option);
                            if (candidate.shorterThan(best)) {
                                best = candidate;
                                out.chosen.put(id, option);
                            }
                        }
                        if (best == null) out.blocked.add(id);
                        else out.add(best);
                    } else {
                        for (var prev : n.requires) out.add(expand(prev));
                    }
                }
                out.nodes.put(id, n);
            }
            visiting.remove(id);
            if (out.blocked.isEmpty()) solved.put(id, out);
            return out;
        }
    }
}
