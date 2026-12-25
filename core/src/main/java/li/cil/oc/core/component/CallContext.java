package li.cil.oc.core.component;

/** Services provided by the computer making this call, not by the device. */
@FunctionalInterface
public interface CallContext {
    boolean signal(String name, Object... args);
}
