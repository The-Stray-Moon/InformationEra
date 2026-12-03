package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsDraftTest {

    @Test
    void defaultsMatchDeclaredDefaults() {
        SettingsDraft draft = SettingsDraft.defaults();
        assertTrue(draft.booleanValue("doubleClickViewsRecipe"));
        assertTrue(draft.booleanValue("hideExplorerOnRecipeViewer"));
        assertFalse(draft.booleanValue("showDiskCountInTooltips"));
        assertEquals("ASK", draft.enumValue("fileConflict"));
        assertEquals("ASK", draft.enumValue("crossDriveQuantity"));
        assertEquals("ASK", draft.enumValue("chipInitMode"));
        assertEquals("0", draft.exactText());
        assertNull(draft.validate());
    }

    @Test
    void exactQuantityRequiresPositiveValueOnlyWhenSelected() {
        SettingsDraft draft = SettingsDraft.defaults();
        draft.setEnumValue("crossDriveQuantity", "EXACT");
        assertTrue(draft.exactEnabled());
        assertEquals("informationera.settings.error.exact_required", draft.validate());

        assertTrue(draft.setExactText("5"));
        assertNull(draft.validate());

        draft.setEnumValue("crossDriveQuantity", "ASK");
        assertFalse(draft.exactEnabled());
        draft.setExactText("0");
        assertNull(draft.validate());
    }

    @Test
    void nonNumericExactQuantityBlocksSave() {
        SettingsDraft draft = SettingsDraft.defaults();
        draft.setEnumValue("crossDriveQuantity", "EXACT");
        assertFalse(draft.setExactText("many"));
        assertEquals("informationera.settings.error.invalid_number", draft.validate());
        assertEquals("", draft.exactText());
        assertEquals(0, draft.toSettings().prompts().crossDriveQuantityExact());
    }

    @Test
    void invalidEnumValueIsIgnored() {
        SettingsDraft draft = SettingsDraft.defaults();
        draft.setEnumValue("fileConflict", "NOT_A_BUTTON");
        assertEquals("ASK", draft.enumValue("fileConflict"));
        draft.setEnumValue("fileConflict", "skip_all");
        assertEquals("SKIP_ALL", draft.enumValue("fileConflict"));
    }

    @Test
    void resetOnlyTouchesEditableFields() {
        SettingsDraft draft = SettingsDraft.defaults();
        draft.setBooleanValue("showDiskCountInTooltips", true);
        draft.setBooleanValue("doubleClickViewsRecipe", false);
        draft.setEnumValue("templateOverwrite", "CANCEL");
        draft.setEnumValue("crossDriveQuantity", "HALF");

        draft.resetToDefaults();

        assertTrue(draft.booleanValue("doubleClickViewsRecipe"));
        assertFalse(draft.booleanValue("showDiskCountInTooltips"));
        assertEquals("ASK", draft.enumValue("templateOverwrite"));
        assertEquals("ASK", draft.enumValue("crossDriveQuantity"));
        assertNull(draft.validate());
    }

    @Test
    void roundTripKeepsEditableValues() {
        SettingsDraft draft = SettingsDraft.defaults();
        draft.setBooleanValue("hideExplorerOnRecipeViewer", false);
        draft.setBooleanValue("showDiskCountInTooltips", true);
        draft.setEnumValue("fileConflict", "REPLACE_ALL");
        draft.setEnumValue("withdrawAlias", "REMOVE");
        draft.setEnumValue("crossDriveBatchTransfer", "CANCEL");
        draft.setEnumValue("chipInit", "CONFIRM");
        draft.setEnumValue("chipInitMode", "TAG");
        draft.setEnumValue("chipInitAutoCategorization", "OFF");

        ExplorerPreferences.ClientSettings settings = draft.toSettings();
        SettingsDraft restored = SettingsDraft.from(settings);

        assertTrue(draft.matches(settings));
        assertEquals("REPLACE_ALL", restored.enumValue("fileConflict"));
        assertEquals("REMOVE", restored.enumValue("withdrawAlias"));
        assertEquals("CANCEL", restored.enumValue("crossDriveBatchTransfer"));
        assertEquals("TAG", restored.enumValue("chipInitMode"));
        assertFalse(restored.booleanValue("hideExplorerOnRecipeViewer"));
        assertTrue(restored.booleanValue("showDiskCountInTooltips"));
    }

    @Test
    void automaticChipInitializationWarnsWhenIncomplete() {
        SettingsDraft draft = SettingsDraft.defaults();
        draft.setEnumValue("chipInit", "CONFIRM");
        assertEquals("informationera.settings.warning.chip_partial", draft.warning());
        draft.setEnumValue("chipInitMode", "INITIAL");
        assertEquals("informationera.settings.warning.chip_partial", draft.warning());
        draft.setEnumValue("chipInitAutoCategorization", "ON");
        assertNull(draft.warning());
        assertNull(draft.validate());
    }
}
