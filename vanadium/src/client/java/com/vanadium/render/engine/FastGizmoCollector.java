package com.vanadium.render.engine;

/** Duck interface on {@code SimpleGizmoCollector} for zero-allocation empty checks. */
public interface FastGizmoCollector {
    boolean vanadium$isEmpty();
}
