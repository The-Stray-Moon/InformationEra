package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.CrossDriveTransfer;
import cc.sighs.informationera.server.PathRuleSpecial;

/**
 * Client-side answer policy for every real confirmation prompt.
 *
 * <p>All values default to {@code ASK}: the normal modal is shown. A non-ASK value is resolved
 * without opening a window and is applied by the same action method the corresponding button
 * uses, so server-side ticket/validation semantics are unchanged. Invalid/unsupported values
 * fall back to {@code ASK} at read time; the UI never invents a decision.
 *
 * <p>Pure enums and resolution helpers live here so policy behavior can be tested without a
 * Minecraft client. Configuration binding is in {@link ExplorerPreferences}.
 */
final class PromptPolicy {

    /** Generic two-button decision: confirm or cancel. */
    enum Decision {
        ASK, CONFIRM, CANCEL
    }

    /** Same-disk move conflict dialog has five real buttons. */
    enum ConflictDecision {
        ASK, REPLACE, SKIP, REPLACE_ALL, SKIP_ALL, CANCEL
    }

    /** Withdraw dries stock / cross-drive alias step: keep the clicked file, remove aliases, cancel. */
    enum AliasDecision {
        ASK, KEEP, REMOVE, CANCEL
    }

    /** Single-file cross-drive copy quantity stage. EXACT uses crossDriveQuantityExact. */
    enum QuantityDecision {
        ASK, ONE, HALF, MAX, EXACT, CANCEL
    }

    /** Chip initialization dynamic mode. */
    enum ChipModeDecision {
        ASK, TAG, MOD, TAB, INITIAL
    }

    /** Chip initialization "Auto Categorization" checkbox. */
    enum ToggleDecision {
        ASK, ON, OFF
    }

    /** All configured answers in one immutable value. */
    record Policies(ConflictDecision fileConflict,
                    AliasDecision withdrawAlias,
                    Decision templateOverwrite,
                    QuantityDecision crossDriveQuantity,
                    long crossDriveQuantityExact,
                    AliasDecision crossDriveAlias,
                    Decision crossDriveBatchCopy,
                    Decision crossDriveBatchTransfer,
                    Decision chipInit,
                    ChipModeDecision chipInitMode,
                    ToggleDecision chipInitAutoCategorization) {

        static Policies defaults() {
            return new Policies(ConflictDecision.ASK, AliasDecision.ASK, Decision.ASK,
                    QuantityDecision.ASK, 0L, AliasDecision.ASK, Decision.ASK, Decision.ASK,
                    Decision.ASK, ChipModeDecision.ASK, ToggleDecision.ASK);
        }
    }

    enum QuantityKind {
        ASK, CANCEL, VALUE
    }

    /** Result of resolving the quantity stage; no dialog is implied for VALUE/CANCEL. */
    record QuantityResolution(QuantityKind kind, long value) {
        static QuantityResolution ask() {
            return new QuantityResolution(QuantityKind.ASK, 0L);
        }

        static QuantityResolution cancel() {
            return new QuantityResolution(QuantityKind.CANCEL, 0L);
        }

        static QuantityResolution value(long value) {
            return new QuantityResolution(QuantityKind.VALUE, Math.max(0L, value));
        }
    }

    enum ChipPlanKind {
        ASK, CANCEL, CONFIRM
    }

    /** Result of resolving the chip initialization prompt. */
    record ChipInitPlan(ChipPlanKind kind, String mode, boolean useAutoCategorizationFolder) {
        static ChipInitPlan ask() {
            return new ChipInitPlan(ChipPlanKind.ASK, "", false);
        }

        static ChipInitPlan cancel() {
            return new ChipInitPlan(ChipPlanKind.CANCEL, "", false);
        }

        static ChipInitPlan confirm(String mode, boolean useAutoCategorizationFolder) {
            return new ChipInitPlan(ChipPlanKind.CONFIRM, mode, useAutoCategorizationFolder);
        }
    }

    private PromptPolicy() {
    }

    /**
     * Resolve the single-file copy quantity. ASK means show the slider; CANCEL aborts the ticket
     * without writing; VALUE is clamped to [1, maxQuantity].
     */
    static QuantityResolution resolveQuantity(QuantityDecision decision, long available,
                                              long maxQuantity, long exact) {
        if (decision == null) {
            return QuantityResolution.ask();
        }
        if (decision == QuantityDecision.ASK) {
            return QuantityResolution.ask();
        }
        if (decision == QuantityDecision.CANCEL) {
            return QuantityResolution.cancel();
        }
        if (available <= 0L || maxQuantity <= 0L) {
            return QuantityResolution.ask();
        }
        long value;
        switch (decision) {
            case ONE -> value = 1L;
            case HALF -> value = CrossDriveTransfer.copyHalf(available);
            case MAX -> value = maxQuantity;
            case EXACT -> {
                if (exact <= 0) {
                    return QuantityResolution.ask();
                }
                value = exact;
            }
            default -> {
                return QuantityResolution.ask();
            }
        }
        value = Math.max(1L, Math.min(maxQuantity, value));
        return QuantityResolution.value(value);
    }

    /** Resolve chip initialization; partial configuration or failures fall back to ASK. */
    static ChipInitPlan resolveChipInit(Decision chipInit, ChipModeDecision mode,
                                        ToggleDecision autoCategorization) {
        if (chipInit == Decision.CANCEL) {
            return ChipInitPlan.cancel();
        }
        if (chipInit != Decision.CONFIRM || mode == null || mode == ChipModeDecision.ASK
                || autoCategorization == null || autoCategorization == ToggleDecision.ASK) {
            return ChipInitPlan.ask();
        }
        String wireMode = switch (mode) {
            case TAG -> PathRuleSpecial.TAG;
            case MOD -> PathRuleSpecial.MOD;
            case TAB -> PathRuleSpecial.TAB;
            case INITIAL -> PathRuleSpecial.INITIAL;
            default -> "";
        };
        if (wireMode.isEmpty()) {
            return ChipInitPlan.ask();
        }
        return ChipInitPlan.confirm(wireMode, autoCategorization == ToggleDecision.ON);
    }
}
