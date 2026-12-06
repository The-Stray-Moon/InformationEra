package cc.sighs.informationera.net;

/** 工作台请求类型；与 {@link WorkbenchRequestPacket} 的 {@code kind} 一一对应。 */
public final class WorkbenchRequestType {

    public static final int OPEN = 1;
    public static final int STATUS = 2;
    public static final int CRAFT = 3;

    private WorkbenchRequestType() {
    }
}
