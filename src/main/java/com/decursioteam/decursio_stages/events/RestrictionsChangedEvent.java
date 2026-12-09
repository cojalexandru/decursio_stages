package com.decursioteam.decursio_stages.events;

import net.minecraftforge.eventbus.api.Event;
import java.util.Set;

public final class RestrictionsChangedEvent extends Event {
    private final Set<String> changed;
    private final boolean full;
    public RestrictionsChangedEvent(Set<String> changed, boolean full) {
        this.changed = Set.copyOf(changed);
        this.full = full;
    }
    public Set<String> changed() { return changed; }
    public boolean full() { return full; }
}
