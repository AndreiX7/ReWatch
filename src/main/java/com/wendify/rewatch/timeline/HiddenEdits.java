package com.wendify.rewatch.timeline;

import java.util.List;

/** Which animated players and mobs have their edits switched off (the eye), so a video would show them as recorded. */
public final class HiddenEdits {
    private HiddenEdits() {
    }

    /** Names of the actors whose animation is hidden, leaving out those with nothing to hide. */
    public static List<String> names(Timeline timeline) {
        return timeline.actors().stream().filter(a -> !a.visible && hasEdits(a)).map(a -> a.name).toList();
    }

    private static boolean hasEdits(Actor a) {
        return !a.pose().isEmpty() || !a.hidden().isEmpty() || !a.mouth().isEmpty() || !a.look().isEmpty();
    }

    /** "Zombie, Steve, Cow +2": the first three names and how many more. */
    public static String list(List<String> names) {
        String first = String.join(", ", names.subList(0, Math.min(3, names.size())));
        return names.size() > 3 ? first + " +" + (names.size() - 3) : first;
    }
}
