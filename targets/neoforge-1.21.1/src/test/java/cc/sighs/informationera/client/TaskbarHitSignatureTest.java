package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 任务栏命中签名只在真正变化时报告变化，避免每 tick 全量重建命中缓存。 */
public class TaskbarHitSignatureTest {

    @Test
    public void firstSignatureIsReportedSoInitialLayoutRebuildsOnce() {
        TaskbarHitSignature signature = new TaskbarHitSignature();

        assertTrue(signature.update("start=none;explorer=none;group=8.00px,87.00px,7"));
    }

    @Test
    public void identicalSignatureDoesNotReportChange() {
        TaskbarHitSignature signature = new TaskbarHitSignature();
        String value = "start=flex;explorer=flex;group=8.00px,87.00px,7";

        assertTrue(signature.update(value));
        assertFalse(signature.update(value));
        assertFalse(signature.update(value));
    }

    @Test
    public void displayPositionAndChildCountChangesAreReported() {
        TaskbarHitSignature signature = new TaskbarHitSignature();
        signature.update("start=none;explorer=none;group=8.00px,87.00px,7");

        assertTrue(signature.update("start=flex;explorer=none;group=8.00px,87.00px,7"));
        assertTrue(signature.update("start=flex;explorer=flex;group=8.00px,87.00px,7"));
        assertTrue(signature.update("start=flex;explorer=flex;group=12.00px,87.00px,7"));
        assertTrue(signature.update("start=flex;explorer=flex;group=12.00px,40.00px,7"));
        assertTrue(signature.update("start=flex;explorer=flex;group=12.00px,40.00px,8"));
    }

    @Test
    public void revertingToAPreviousValueIsStillAChange() {
        TaskbarHitSignature signature = new TaskbarHitSignature();
        signature.update("start=flex;group=8.00px,87.00px,7");

        assertTrue(signature.update("start=none;group=8.00px,87.00px,7"));
        assertTrue(signature.update("start=flex;group=8.00px,87.00px,7"));
    }
}
