package li.cil.oc.core.network;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** A host-thread graph containing all wired networks in one runtime. */
public final class ComponentNetwork {
    private final Map<UUID, Node> nodes = new HashMap<>();
    private final ArrayDeque<Runnable> signals = new ArrayDeque<>();
    private boolean dispatching;

    public Node addNode(Visibility reachability) {
        return addNode(UUID.randomUUID(), reachability);
    }

    public Node addNode(UUID address, Visibility reachability) {
        return add(address, reachability, null);
    }

    public Node addComputer(UUID address, CallContext caller) {
        return add(address, Visibility.NETWORK, Objects.requireNonNull(caller));
    }

    private Node add(UUID address, Visibility reachability, CallContext caller) {
        var node = new Node(address, reachability, caller);
        if (nodes.putIfAbsent(address, node) != null) {
            throw new IllegalArgumentException("Duplicate node address: " + address);
        }
        return node;
    }

    // A cut can leave several disjoint groups. Visit each affected group once.
    private void refresh(Collection<Node> roots) {
        var pending = new LinkedHashSet<>(roots);
        while (!pending.isEmpty()) {
            var group = pending.getFirst().connected();
            pending.removeAll(group);
            for (Node node : group) {
                if (node.caller != null) node.discover(group);
            }
        }
        dispatchSignals();
    }

    // All views are committed first. Edits by a listener append to this same delivery pass.
    private void dispatchSignals() {
        if (dispatching || signals.isEmpty()) return;
        dispatching = true;
        RuntimeException failure = null;
        try {
            while (!signals.isEmpty()) {
                try {
                    signals.remove().run();
                } catch (RuntimeException e) {
                    if (failure == null) failure = e;
                    else if (failure != e) failure.addSuppressed(e);
                }
            }
        } finally {
            signals.clear();
            dispatching = false;
        }
        if (failure != null) throw failure;
    }

    public final class Node {
        private final UUID address;
        private final Visibility reachability;
        private final CallContext caller;
        private final Set<Node> neighbors = new LinkedHashSet<>();
        private Component<?> component;
        private Visibility visibility = Visibility.NONE;
        private Map<UUID, String> visible = Map.of();
        private UUID powerSource;
        private long poweredAt;

        private Node(UUID address, Visibility reachability, CallContext caller) {
            this.address = Objects.requireNonNull(address);
            this.reachability = Objects.requireNonNull(reachability);
            this.caller = caller;
        }

        public UUID address() {
            return address;
        }

        private void checkActive() {
            if (nodes.get(address) != this) throw new IllegalStateException("Removed node: " + address);
        }

        private void checkPeer(Node other) {
            checkActive();
            if (other == this || nodes.get(other.address) != other) {
                throw new IllegalArgumentException("Expected a different active node in this network");
            }
        }

        /** Validate all sockets before unplugging anything. Update discovery once for the whole edit. */
        public void replaceParts(List<Node> old, List<Node> next, Runnable commit) {
            checkActive();
            for (var part : next) {
                checkPeer(part);
                if (part.component == null || part.visibility == Visibility.NONE)
                    throw new IllegalArgumentException("Expected an attached device");
                for (var peer : part.neighbors) {
                    if (peer != this && peer.caller != null)
                        throw new IllegalStateException("Part already installed");
                }
            }
            for (var part : old) {
                neighbors.remove(part);
                part.neighbors.remove(this);
            }
            for (var part : next) {
                neighbors.add(part);
                part.neighbors.add(this);
            }
            // Discovery may call back into the machine or throw. The graph is committed either way.
            commit.run();
            for (var part : old) {
                if (!next.contains(part) && part.component != null && part.component.device() instanceof Component.Detachable device)
                    device.detach(caller);
            }
            var affected = new ArrayList<Node>();
            affected.add(this);
            for (var part : old) if (nodes.get(part.address) == part) affected.add(part);
            refresh(affected);
        }

        public boolean connect(Node other) {
            checkPeer(other);
            if (!neighbors.add(other)) return false;
            other.neighbors.add(this);
            if (!isPassiveLeaf() && !other.isPassiveLeaf()) refresh(List.of(this));
            return true;
        }

        // Adding or removing a cable end cannot change any computer's visible components.
        private boolean isPassiveLeaf() {
            return caller == null && visibility == Visibility.NONE && neighbors.size() == 1;
        }

        public boolean disconnect(Node other) {
            checkPeer(other);
            boolean affectsDiscovery = !isPassiveLeaf() && !other.isPassiveLeaf();
            if (!neighbors.remove(other)) return false;
            other.neighbors.remove(this);
            if (affectsDiscovery) refresh(List.of(this, other));
            return true;
        }

        public void remove() {
            checkActive();
            nodes.remove(address);
            for (Node other : neighbors) other.neighbors.remove(this);
            List<Node> affected = isPassiveLeaf() ? List.of() : List.copyOf(neighbors);
            neighbors.clear();
            visible = Map.of();
            refresh(affected);
        }

        private Set<Node> connected() {
            var seen = new LinkedHashSet<Node>();
            var pending = new ArrayDeque<Node>();
            seen.add(this);
            pending.add(this);
            while (!pending.isEmpty()) {
                for (Node next : pending.remove().neighbors) {
                    if (seen.add(next)) pending.add(next);
                }
            }
            return seen;
        }

        public boolean canReach(UUID address) {
            checkActive();
            var target = nodes.get(address);
            if (target == null) return false;
            return switch (target.reachability) {
                case NONE -> false;
                case NEIGHBORS -> neighbors.contains(target);
                case NETWORK -> connected().contains(target);
            };
        }

        /** Route by reachability, then let each accepting peer notify its own visible computers. */
        public <T> void emitAtPeers(Class<T> type, Predicate<T> accepts, String name, Object... args) {
            checkActive();
            Objects.requireNonNull(name);
            var peers = connected().stream().filter(n -> n != this && n.component != null)
                    .filter(n -> n.reachability == Visibility.NETWORK ||
                            n.reachability == Visibility.NEIGHBORS && neighbors.contains(n))
                    .filter(n -> type.isInstance(n.component.device()) && accepts.test(type.cast(n.component.device())))
                    .toList();
            for (var peer : peers) peer.enqueueEvent(name, args);
            dispatchSignals();
        }

        public void attach(Component<?> component, Visibility visibility) {
            checkActive();
            if (this.component != null) throw new IllegalStateException("Component already attached");
            checkVisibility(visibility);
            this.component = Objects.requireNonNull(component);
            this.visibility = visibility;
            refresh(List.of(this));
        }

        private void checkVisibility(Visibility visibility) {
            if (visibility.compareTo(reachability) > 0) {
                throw new IllegalArgumentException("Component visibility exceeds node reachability");
            }
        }

        public void setVisibility(Visibility visibility) {
            checkActive();
            if (component == null) throw new IllegalStateException("No component attached");
            checkVisibility(visibility);
            if (this.visibility == visibility) return;
            this.visibility = visibility;
            refresh(List.of(this));
        }

        private void discover(Set<Node> group) {
            var next = new LinkedHashMap<UUID, String>();
            for (Node target : group) {
                if (target.component == null) continue;
                if (target == this || target.visibility == Visibility.NETWORK ||
                        (target.visibility == Visibility.NEIGHBORS && neighbors.contains(target))) {
                    next.put(target.address, target.component.type().name());
                }
            }
            var previous = visible;
            visible = Collections.unmodifiableMap(next);
            previous.forEach((id, name) -> {
                if (!next.containsKey(id)) enqueue("component_removed", id, name);
            });
            next.forEach((id, name) -> {
                if (!previous.containsKey(id)) enqueue("component_added", id, name);
            });
        }

        private void enqueue(String event, UUID id, String name) {
            signals.add(() -> {
                if (nodes.get(address) == this) caller.signal(event, id.toString(), name);
            });
        }

        public Map<UUID, String> components() {
            checkActive();
            return visible;
        }

        private Component<?> resolve(UUID address) {
            if (!components().containsKey(address)) throw new NoSuchElementException("No such component: " + address);
            return nodes.get(address).component;
        }

        /** Resolve a device for another trusted component, rechecking visibility on every call. */
        public Object device(UUID address) {
            return components().containsKey(address) ? nodes.get(address).component.device() : null;
        }

        /** Only directly attached components receive the computer's stop notification. */
        public List<Component.StopListener> stopListeners() {
            var listeners = new ArrayList<Component.StopListener>();
            for (var peer : neighbors) {
                if (visible.containsKey(peer.address) && peer.component.device() instanceof Component.StopListener listener)
                    listeners.add(listener);
            }
            return listeners;
        }

        /** A shared device draws from the lowest-address active computer that can see it. */
        public void powerComponents(long tick, Predicate<CallContext> active) {
            for (var id : components().keySet()) {
                var device = nodes.get(id);
                if (!(device.component.device() instanceof Component.PowerConsumer consumer)) continue;
                // A previous owner may have shut down between host calls in this frame.
                if (device.poweredAt == tick && device.powerSource != null && !address.equals(device.powerSource)) continue;
                boolean owner = true;
                for (var peer : nodes.values()) {
                    if (peer.address.compareTo(address) < 0 && peer.caller != null &&
                            peer.visible.containsKey(id) && active.test(peer.caller)) {
                        owner = false;
                        break;
                    }
                }
                if (owner) {
                    device.poweredAt = tick;
                    device.powerSource = address;
                    consumer.updatePower(caller);
                }
            }
        }

        public void emitFrom(UUID source, String name, Object... args) {
            resolve(source);
            nodes.get(source).emit(name, args);
        }

        /** Deliver an event with this device's address prepended to its arguments. */
        public void emit(String name, Object... args) {
            checkActive();
            if (component == null) throw new IllegalStateException("No component attached");
            Objects.requireNonNull(name);
            enqueueEvent(name, args);
            dispatchSignals();
        }

        private void enqueueEvent(String name, Object[] args) {
            Object[] event = new Object[args.length + 1];
            event[0] = address.toString();
            System.arraycopy(args, 0, event, 1, args.length);
            for (var target : connected()) {
                if (!target.visible.containsKey(address)) continue;
                signals.add(() -> {
                    if (nodes.get(address) == this && target.visible.containsKey(address)) {
                        target.caller.signal(name, event.clone());
                    }
                });
            }
        }

        public ComponentType<?> type(UUID address) {
            return resolve(address).type();
        }

        public Object[] invoke(UUID address, String method, Object... args) throws Exception {
            return resolve(address).invoke(method, caller, args);
        }
    }
}
