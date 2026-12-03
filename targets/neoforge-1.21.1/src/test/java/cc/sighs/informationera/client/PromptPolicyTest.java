package cc.sighs.informationera.client;

import cc.sighs.informationera.server.PathRuleSpecial;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptPolicyTest {

    @Test
    void everyPolicyDefaultsToAsk() {
        PromptPolicy.Policies policies = PromptPolicy.Policies.defaults();
        assertEquals(PromptPolicy.ConflictDecision.ASK, policies.fileConflict());
        assertEquals(PromptPolicy.AliasDecision.ASK, policies.withdrawAlias());
        assertEquals(PromptPolicy.Decision.ASK, policies.templateOverwrite());
        assertEquals(PromptPolicy.QuantityDecision.ASK, policies.crossDriveQuantity());
        assertEquals(PromptPolicy.AliasDecision.ASK, policies.crossDriveAlias());
        assertEquals(PromptPolicy.Decision.ASK, policies.crossDriveBatchCopy());
        assertEquals(PromptPolicy.Decision.ASK, policies.crossDriveBatchTransfer());
        assertEquals(PromptPolicy.Decision.ASK, policies.chipInit());
    }

    @Test
    void unloadedClientConfigFallsBackToAsk() {
        PromptPolicy.Policies policies = ExplorerPreferences.prompts();
        assertEquals(PromptPolicy.ConflictDecision.ASK, policies.fileConflict());
        assertEquals(PromptPolicy.AliasDecision.ASK, policies.withdrawAlias());
        assertEquals(PromptPolicy.Decision.ASK, policies.templateOverwrite());
        assertEquals(PromptPolicy.QuantityDecision.ASK, policies.crossDriveQuantity());
        assertEquals(PromptPolicy.AliasDecision.ASK, policies.crossDriveAlias());
        assertEquals(PromptPolicy.Decision.ASK, policies.crossDriveBatchCopy());
        assertEquals(PromptPolicy.Decision.ASK, policies.crossDriveBatchTransfer());
        assertEquals(PromptPolicy.Decision.ASK, policies.chipInit());
        assertEquals(0, policies.crossDriveQuantityExact());
    }

    @Test
    void quantityAnswersResolveToOneHalfMaxExactOrAsk() {
        assertEquals(PromptPolicy.QuantityKind.ASK,
                PromptPolicy.resolveQuantity(PromptPolicy.QuantityDecision.ASK, 7L, 7L, 0).kind());
        assertEquals(PromptPolicy.QuantityKind.CANCEL,
                PromptPolicy.resolveQuantity(PromptPolicy.QuantityDecision.CANCEL, 7L, 7L, 0).kind());
        assertEquals(1L, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.ONE, 7L, 7L, 0).value());
        assertEquals(4L, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.HALF, 7L, 7L, 0).value());
        assertEquals(3L, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.HALF, 6L, 3L, 0).value(),
                "HALF is clamped to target capacity");
        assertEquals(3L, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.MAX, 7L, 3L, 0).value());
        assertEquals(5L, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.EXACT, 7L, 7L, 5).value());
        assertEquals(7L, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.EXACT, 7L, 7L, 99).value(),
                "explicit quantity never exceeds source/target limits");
        assertEquals(PromptPolicy.QuantityKind.ASK, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.EXACT, 7L, 7L, 0).kind(),
                "invalid exact value falls back to ASK");
        assertEquals(PromptPolicy.QuantityKind.ASK, PromptPolicy.resolveQuantity(
                PromptPolicy.QuantityDecision.HALF, 0L, 0L, 0).kind());
    }

    @Test
    void chipInitializationRequiresBothStagesBeforeAutomating() {
        PromptPolicy.ChipInitPlan ask = PromptPolicy.resolveChipInit(
                PromptPolicy.Decision.ASK, PromptPolicy.ChipModeDecision.TAG,
                PromptPolicy.ToggleDecision.ON);
        assertEquals(PromptPolicy.ChipPlanKind.ASK, ask.kind());

        PromptPolicy.ChipInitPlan partial = PromptPolicy.resolveChipInit(
                PromptPolicy.Decision.CONFIRM, PromptPolicy.ChipModeDecision.ASK,
                PromptPolicy.ToggleDecision.ON);
        assertEquals(PromptPolicy.ChipPlanKind.ASK, partial.kind(),
                "mode ASK makes the whole initialization ask");

        PromptPolicy.ChipInitPlan cancel = PromptPolicy.resolveChipInit(
                PromptPolicy.Decision.CANCEL, PromptPolicy.ChipModeDecision.TAG,
                PromptPolicy.ToggleDecision.ON);
        assertEquals(PromptPolicy.ChipPlanKind.CANCEL, cancel.kind());

        PromptPolicy.ChipInitPlan confirm = PromptPolicy.resolveChipInit(
                PromptPolicy.Decision.CONFIRM, PromptPolicy.ChipModeDecision.INITIAL,
                PromptPolicy.ToggleDecision.OFF);
        assertEquals(PromptPolicy.ChipPlanKind.CONFIRM, confirm.kind());
        assertEquals(PathRuleSpecial.INITIAL, confirm.mode());
        assertFalse(confirm.useAutoCategorizationFolder());
        assertTrue(PromptPolicy.resolveChipInit(PromptPolicy.Decision.CONFIRM,
                PromptPolicy.ChipModeDecision.TAB, PromptPolicy.ToggleDecision.ON)
                .useAutoCategorizationFolder());
    }
}
