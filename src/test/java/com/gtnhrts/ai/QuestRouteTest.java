package com.gtnhrts.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.gtnhrts.ai.QuestRoute.Gate.*;
import static org.junit.jupiter.api.Assertions.*;

class QuestRouteTest {
    private static UUID id(int n) { return new UUID(0, n); }

    private static QuestRoute.Node step(int n, QuestRoute.Gate gate, Integer... needs) {
        return new QuestRoute.Node(id(n), Stream.of(needs).map(QuestRouteTest::id).toList(), gate, false,
                needs.length == 0, true);
    }

    private static List<UUID> ids(QuestRoute result) {
        return result.steps().stream().map(QuestRoute.Node::id).toList();
    }

    @Test void sharesAncestorsAcrossSeveralGoalsAndOrdersReadyTargetsFirst() {
        var book = Map.of(id(1), step(1, ALL), id(2), step(2, ALL, 1), id(3), step(3, ALL, 1),
                id(4), step(4, ALL), id(5), step(5, ALL, 2, 4));
        var route = QuestRoute.plan(List.of(id(5), id(3)), Map.of(), book::get);
        assertEquals(List.of(id(1), id(4), id(2), id(5), id(3)), ids(route));
        assertEquals(id(4), route.next(Set.of(id(1))));
        assertNull(route.next(Set.of(id(1), id(4))));
    }

    @Test void alternativePrefersShorterViablePathAndAcceptsAnExplicitBranch() {
        var book = Map.of(id(1), step(1, ALL), id(2), step(2, ALL, 1), id(3), step(3, ALL),
                id(4), step(4, ANY, 99, 2, 3), id(5), step(5, ALL, 4));
        var result = QuestRoute.plan(List.of(id(5)), Map.of(), book::get);
        assertEquals(List.of(id(3), id(4), id(5)), ids(result));
        assertEquals(Map.of(id(4), id(3)), result.branches());
        var chosen = QuestRoute.plan(List.of(id(5)), Map.of(id(4), id(2)), book::get);
        assertEquals(List.of(id(1), id(2), id(4), id(5)), ids(chosen));
        assertTrue(QuestRoute.plan(List.of(id(5)), Map.of(id(4), id(6)), book::get).blocked().contains(id(4)));
    }

    @Test void onlyTheBookCanUnlockOrCompleteSteps() {
        var book = Map.of(id(1), new QuestRoute.Node(id(1), List.of(), ALL, true, false, true),
                id(2), step(2, ALL, 1), id(3), new QuestRoute.Node(id(3), List.of(id(8)), ALL, false, true, false),
                id(4), step(4, MANUAL, 1, 2), id(5), step(5, ALL, 6), id(6), step(6, ALL, 5));
        var route = QuestRoute.plan(List.of(id(2), id(3), id(4), id(5)), Map.of(), book::get);
        assertEquals(Set.of(id(4), id(5)), route.blocked());
        assertFalse(ids(route).contains(id(1)));
        assertFalse(ids(route).contains(id(8)));
        assertEquals(id(3), route.next(Set.of()));
        assertNull(route.next(Set.of(id(3))));
    }
}
