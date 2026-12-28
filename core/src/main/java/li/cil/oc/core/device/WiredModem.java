package li.cil.oc.core.device;

import li.cil.oc.core.network.ComponentNetwork;

/** Wired-only device for hosts that attach the component themselves. */
public final class WiredModem extends Modem {
    public WiredModem(ComponentNetwork.Node node) {
        super(node);
    }
}
