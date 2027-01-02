package com.wendify.rewatch.compat;

/** A piece of land as another mod draws it, added to its class. */
public interface LandSection {
    /** Whether it has to stay out of the picture, see {@link com.wendify.rewatch.replay.ReplayLand#look}. */
    boolean rewatch$isHidden();
}
