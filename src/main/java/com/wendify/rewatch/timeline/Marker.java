package com.wendify.rewatch.timeline;

/** A named point on the timeline, dropped while recording (F7) or added in the editor. */
public record Marker(long timeMs, String name) {
}
