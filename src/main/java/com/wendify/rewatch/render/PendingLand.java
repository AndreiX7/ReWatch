package com.wendify.rewatch.render;

/**
 * Something in the game's own terrain renderer that can still have work under way after a frame. The game's own answer
 * ({@code hasRenderedAllSections}) only counts pieces of land waiting to be built or uploaded: not those being built,
 * nor the search for what the camera sees, which runs in the background.
 */
public interface PendingLand {
    /** Whether the frame just drawn may lack land that is on its way. Always false while another mod draws the land. */
    boolean rewatch$pending();
}
