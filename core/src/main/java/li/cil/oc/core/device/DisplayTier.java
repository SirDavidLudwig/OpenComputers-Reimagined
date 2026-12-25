package li.cil.oc.core.device;

/** Hardware limits shared by screens and graphics cards. */
public enum DisplayTier {
    ONE(50, 16, 1),
    TWO(80, 25, 4),
    THREE(160, 50, 8);

    public final int width;
    public final int height;
    public final int depth;

    DisplayTier(int width, int height, int depth) {
        this.width = width;
        this.height = height;
        this.depth = depth;
    }
}
