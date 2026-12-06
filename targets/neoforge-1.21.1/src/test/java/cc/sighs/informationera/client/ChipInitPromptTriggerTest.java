package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 初始化提示只由显式打开资源管理器触发；迟到状态包和取消都不能造成循环。 */
public class ChipInitPromptTriggerTest {

    @Test
    public void serverStateAloneNeverArmsThePrompt() {
        ChipInitPromptTrigger trigger = new ChipInitPromptTrigger();
        assertFalse(trigger.consumeAutoPrompt("chip-1"));
        trigger.rememberChip("chip-1");
        assertFalse(trigger.consumeAutoPrompt("chip-1"));
    }

    @Test
    public void explorerOpenConsumesOnlyOneBlankChipState() {
        ChipInitPromptTrigger trigger = new ChipInitPromptTrigger();
        trigger.explorerOpened();
        trigger.rememberChip("chip-1");
        assertTrue(trigger.consumeAutoPrompt("chip-1"));
        // 同一枚芯片后续的每个状态包都不能再次弹。
        assertFalse(trigger.consumeAutoPrompt("chip-1"));
    }

    @Test
    public void cancelSuppressesLateStateUntilNextExplorerOpen() {
        ChipInitPromptTrigger trigger = new ChipInitPromptTrigger();
        trigger.explorerOpened();
        trigger.rememberChip("chip-1");
        assertTrue(trigger.consumeAutoPrompt("chip-1"));
        trigger.dismiss("chip-1");
        trigger.rememberChip("chip-1");
        assertFalse(trigger.consumeAutoPrompt("chip-1"));

        trigger.explorerOpened();
        trigger.rememberChip("chip-1");
        assertTrue(trigger.consumeAutoPrompt("chip-1"));
    }

    @Test
    public void chipChangeClearsOldDismissal() {
        ChipInitPromptTrigger trigger = new ChipInitPromptTrigger();
        trigger.explorerOpened();
        trigger.rememberChip("chip-a");
        assertTrue(trigger.consumeAutoPrompt("chip-a"));
        trigger.dismiss("chip-a");
        assertFalse(trigger.consumeAutoPrompt("chip-a"));

        assertTrue(trigger.rememberChip("chip-b"));
        trigger.explorerOpened();
        assertTrue(trigger.consumeAutoPrompt("chip-b"));
    }

    @Test
    public void emptyChipIsNeverPrompted() {
        ChipInitPromptTrigger trigger = new ChipInitPromptTrigger();
        trigger.explorerOpened();
        assertFalse(trigger.consumeAutoPrompt("  "));
        assertFalse(trigger.consumeAutoPrompt(null));
    }
}
