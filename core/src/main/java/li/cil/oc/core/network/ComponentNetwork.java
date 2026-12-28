package li.cil.oc.core.network;

import li.cil.oc.core.component.CallContext;
import li.cil.oc.core.component.Component;
import li.cil.oc.core.component.ComponentType;
import li.cil.oc.core.runtime.EnergyBuffer;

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

/** Topology changes run on one host thread. Workers read published discovery snapshots. */
public final class ComponentNetwork {
    private final Map<UUID, Node> nodes = new HashMap<>();
    private final ArrayDeque<Runnable> signals = new ArrayDeque<>();
    private boolean dispatching;
    private Set<Node> deferred;

    public boolean contains(UUID address) { return nodes.containsKey(address); }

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

    /** Publish discovery once for a host topology edit. Completed changes stand if the edit fails. */
    public void batch(Runnable edit) {
        if (deferred != null) {
            edit.run();
            return;
        }
        var roots = new LinkedHashSet<Node>();
        deferred = roots;
        try {
            edit.run();
        } finally {
            deferred = null;
            roots.removeIf(node -> node.removed);
            refresh(roots);
        }
    }

    // A cut can leave several disjoint groups. Visit each affected group once.
    private void refresh(Collection<Node> roots) {
        if (deferred != null) {
            deferred.addAll(roots);
            return;
        }
        var pending = new LinkedHashSet<>(roots);
        while (!pending.isEmpty()) {
            var group = pending.getFirst().connected();
            pending.removeAll(group);
            var batteries = group.stream().map(n -> n.buffer).filter(Objects::nonNull).toList();
            EnergyBuffer.link(batteries);
            for (var node : group) node.networkPower = batteries.isEmpty() ? null : batteries.getFirst();
            var computers = group.stream().filter(n -> n.caller != null).toList();
            var ports = new HashMap<Object, Component.Port>();
            for (var node : group) {
                if (node.component != null && node.visibility == Visibility.NETWORK
                        && node.component.device() instanceof Component.Port port)
                    ports.merge(port.owner(), port, (a,b) -> a.side() < b.side() ? a : b);
            }
            for (var node : computers) node.discover(group, ports);
            for (var node : group) {
                if (node.component != null) node.observers = node.visibility == Visibility.NETWORK
                        && !(node.component.device() instanceof Component.Port) ? computers :
                        computers.stream().filter(pc -> pc.view.devices.containsKey(node.address)).toList();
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
        private record View(Map<UUID, String> names, Map<UUID, Node> devices) {}
        private volatile View view = new View(Map.of(), Map.of());
        private volatile List<Node> observers = List.of();
        private volatile boolean removed;
        private UUID powerSource;
        private long poweredAt;

        private Node(UUID address, Visibility reachability, CallContext caller) {
            this.address = Objects.requireNonNull(address);
            this.reachability = Objects.requireNonNull(reachability);
            this.caller = caller;
        }

        private EnergyBuffer buffer, networkPower;

        public EnergyBuffer addBuffer() {
            checkActive();
            if (buffer != null) throw new IllegalStateException("Already has a buffer");
            buffer = new EnergyBuffer(ComponentNetwork.this);
            refresh(List.of(this));
            return buffer;
        }

        public EnergyBuffer buffer() { return buffer; }
        public EnergyBuffer networkPower() { return networkPower; }

        public UUID address() {
            return address;
        }

        private void checkActive() {
            if (removed) throw new IllegalStateException("Removed node: " + address);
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
            if (isPassiveLeaf()) networkPower = other.networkPower;
            else if (other.isPassiveLeaf()) other.networkPower = networkPower;
            else refresh(List.of(this));
            return true;
        }

        // During a batch even a hidden leaf may still be visible in the published view.
        private boolean isPassiveLeaf() {
            return deferred == null && buffer == null && caller == null && visibility == Visibility.NONE && neighbors.size() == 1;
        }

        public boolean disconnect(Node other) {
            checkPeer(other);
            boolean affectsDiscovery = !isPassiveLeaf() && !other.isPassiveLeaf();
            if (!neighbors.remove(other)) return false;
            other.neighbors.remove(this);
            if (affectsDiscovery) refresh(List.of(this, other));
            else {
                if (neighbors.isEmpty()) networkPower = buffer;
                if (other.neighbors.isEmpty()) other.networkPower = other.buffer;
            }
            return true;
        }

        public void remove() {
            checkActive();
            nodes.remove(address);
            for (Node other : neighbors) other.neighbors.remove(this);
            List<Node> affected = isPassiveLeaf() ? List.of() : List.copyOf(neighbors);
            neighbors.clear();
            removed = true;
            if (buffer != null) buffer.disconnect();
            networkPower = null;
            if (component != null && component.device() instanceof Component.NodeListener device) device.removed();
            observers = List.of();
            publish(new View(Map.of(), Map.of()));
            refresh(affected);
        }

        /** Physical network snapshot for host operations that also include hidden case ports. */
        public Set<Node> connected() {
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

        private java.util.stream.Stream<Node> reachable() {
            checkActive();
            return connected().stream().filter(n -> n != this && n.component != null)
                    .filter(n -> n.reachability == Visibility.NETWORK ||
                            n.reachability == Visibility.NEIGHBORS && neighbors.contains(n));
        }

        /** Snapshot reachable packet endpoints without exposing them as local hardware. */
        public <T> List<T> peers(Class<T> type) {
            return reachable().map(n -> n.component.device()).filter(type::isInstance).map(type::cast).toList();
        }

        /** Route by reachability, then let each accepting peer notify its own visible computers. */
        public <T> void emitAtPeers(Class<T> type, Predicate<T> accepts, String name, Object... args) {
            checkActive();
            Objects.requireNonNull(name);
            var peers = reachable().filter(n -> type.isInstance(n.component.device())
                    && accepts.test(type.cast(n.component.device()))).toList();
            for (var peer : peers) peer.enqueueEvent(name, args);
            dispatchSignals();
        }

        public void attach(Component<?> component, Visibility visibility) {
            checkActive();
            if (this.component != null) throw new IllegalStateException("Component already attached");
            checkVisibility(visibility);
            this.component = Objects.requireNonNull(component);
            this.visibility = visibility;
            if (component.device() instanceof Component.NodeListener device) device.attached();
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

        private void discover(Set<Node> group, Map<Object, Component.Port> ports) {
            var next = new LinkedHashMap<UUID, String>();
            var devices = new HashMap<UUID, Node>();
            for (Node target : group) {
                if (target.component == null) continue;
                if (target.component.device() instanceof Component.Port port && ports.get(port.owner()) != port)
                    continue;
                if (target == this || target.visibility == Visibility.NETWORK ||
                        (target.visibility == Visibility.NEIGHBORS && neighbors.contains(target))) {
                    next.put(target.address, target.component.type().name());
                    devices.put(target.address, target);
                }
            }
            var previous = view.names;
            publish(new View(Collections.unmodifiableMap(next), devices));
            previous.forEach((id, name) -> {
                if (!next.containsKey(id)) enqueue("component_removed", id, name);
            });
            next.forEach((id, name) -> {
                if (!previous.containsKey(id)) enqueue("component_added", id, name);
            });
        }

        private void publish(View next) {
            var previous = view;
            view = next;
            previous.devices.forEach((id, old) -> {
                if (next.devices.get(id) != old && old.component.device() instanceof Component.Shared shared) {
                    synchronized (shared.mutex()) { shared.detach(caller); }
                }
            });
        }

        private void enqueue(String event, UUID id, String name) {
            signals.add(() -> {
                if (nodes.get(address) == this) caller.signal(event, id.toString(), name);
            });
        }

        public Map<UUID, String> components() {
            checkActive();
            return view.names;
        }

        private Node resolve(UUID address) {
            checkActive();
            var target = view.devices.get(address);
            if (target == null) throw new NoSuchElementException("No such component: " + address);
            return target;
        }

        /** Connected computers that can actually see this device. */
        public List<CallContext> observers() {
            return observers.stream().map(peer -> peer.caller).toList();
        }

        /** Resolve a device for another trusted component, rechecking visibility on every call. */
        public Object device(UUID address) {
            checkActive();
            var target = view.devices.get(address);
            return target == null ? null : target.component.device();
        }

        /** Host-thread snapshot of directly connected devices, excluding indirect cable paths. */
        public <T> List<T> neighbors(Class<T> type) {
            checkActive();
            var devices = new ArrayList<T>();
            for (var peer : neighbors) {
                if (peer.visibility != Visibility.NONE && type.isInstance(peer.component.device()))
                    devices.add(type.cast(peer.component.device()));
            }
            return devices;
        }

        /** Only directly attached components receive the computer's stop notification. */
        public List<Component.StopListener> stopListeners() {
            return neighbors(Component.StopListener.class);
        }

        /** A shared device draws from the lowest-address active computer that can see it. */
        public void powerComponents(long tick, Predicate<CallContext> active) {
            for (var id : components().keySet()) {
                var device = nodes.get(id);
                if (!(device.component.device() instanceof Component.PowerConsumer consumer)) continue;
                // A previous owner may have shut down between host calls in this frame.
                if (device.poweredAt == tick && device.powerSource != null && !address.equals(device.powerSource)) continue;
                boolean owner = true;
                for (var peer : device.observers) {
                    if (peer.address.compareTo(address) < 0 && active.test(peer.caller)) {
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
            // A direct GPU callback may run on a worker. Do not walk wires or edit the host signal queue.
            var device = resolve(source);
            var event = device.event(args);
            for (var peer : device.observers) {
                if (peer.view.devices.get(source) == device) peer.caller.signal(name, event.clone());
            }
        }

        /** Deliver an event with this device's address prepended to its arguments. */
        public void emit(String name, Object... args) {
            checkActive();
            if (component == null) throw new IllegalStateException("No component attached");
            Objects.requireNonNull(name);
            enqueueEvent(name, args);
            dispatchSignals();
        }

        private Object[] event(Object[] args) {
            Object[] event = new Object[args.length + 1];
            event[0] = address.toString();
            System.arraycopy(args, 0, event, 1, args.length);
            return event;
        }

        private void enqueueEvent(String name, Object[] args) {
            var event = event(args);
            for (var target : observers) {
                signals.add(() -> {
                    if (nodes.get(address) == this && target.view.devices.get(address) == this) {
                        target.caller.signal(name, event.clone());
                    }
                });
            }
        }

        public ComponentType<?> type(UUID address) {
            return resolve(address).component.type();
        }

        public Object[] invoke(UUID address, String method, Object... args) throws Exception {
            var target = resolve(address);
            if (target.component.device() instanceof Component.Shared shared) {
                synchronized (shared.mutex()) {
                    if (resolve(address) != target) throw new NoSuchElementException("Component replaced");
                    return target.component.invoke(method, caller, args);
                }
            }
            return target.component.invoke(method, caller, args);
        }
    }
}
