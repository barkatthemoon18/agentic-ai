package com.fuad.presentation.touch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class TouchActionRequestTest {

    @Nested
    @DisplayName("TouchActionRequest.Query tests")
    class QueryTests {

        @Test
        void shouldConstructValidQueryAndStripWhitespace() {
            TouchActionRequest.Query query = new TouchActionRequest.Query(
                    "  search term  ",
                    TouchActionRequest.QueryContext.QUERY
            );

            assertEquals("search term", query.text());
            assertEquals(TouchActionRequest.QueryContext.QUERY, query.context());
        }

        @Test
        void shouldAcceptBoundariesForLength() {
            TouchActionRequest.Query minQuery = new TouchActionRequest.Query("a", TouchActionRequest.QueryContext.FILES);
            assertEquals("a", minQuery.text());

            String maxText = "x".repeat(8192);
            TouchActionRequest.Query maxQuery = new TouchActionRequest.Query(maxText, TouchActionRequest.QueryContext.MEDIA);
            assertEquals(maxText, maxQuery.text());
        }

        @Test
        void shouldThrowWhenTextOrContextIsNull() {
            assertThrows(NullPointerException.class, () ->
                    new TouchActionRequest.Query(null, TouchActionRequest.QueryContext.QUERY));

            assertThrows(NullPointerException.class, () ->
                    new TouchActionRequest.Query("valid text", null));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "   ", "\t", "\n", " \t \n "})
        void shouldThrowWhenTextIsEmptyOrOnlyWhitespace(String invalidText) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                    new TouchActionRequest.Query(invalidText, TouchActionRequest.QueryContext.SYSTEM));
            assertEquals("Query length must be between 1 and 8192", ex.getMessage());
        }

        @Test
        void shouldThrowWhenTextExceeds8192Chars() {
            String oversizedText = "x".repeat(8193);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                    new TouchActionRequest.Query(oversizedText, TouchActionRequest.QueryContext.QUERY));
            assertEquals("Query length must be between 1 and 8192", ex.getMessage());
        }

        @ParameterizedTest
        @EnumSource(TouchActionRequest.QueryContext.class)
        void shouldSupportAllQueryContexts(TouchActionRequest.QueryContext context) {
            TouchActionRequest.Query query = new TouchActionRequest.Query("test", context);
            assertEquals(context, query.context());
        }

        @Test
        void shouldSupportRecordEqualityAndToString() {
            TouchActionRequest.Query q1 = new TouchActionRequest.Query("hello", TouchActionRequest.QueryContext.QUERY);
            TouchActionRequest.Query q2 = new TouchActionRequest.Query(" hello ", TouchActionRequest.QueryContext.QUERY);
            TouchActionRequest.Query q3 = new TouchActionRequest.Query("hello", TouchActionRequest.QueryContext.MEDIA);

            assertEquals(q1, q2);
            assertEquals(q1.hashCode(), q2.hashCode());
            assertNotEquals(q1, q3);
            assertTrue(q1.toString().contains("hello"));
        }
    }

    @Nested
    @DisplayName("TouchActionRequest.QuickAction tests")
    class QuickActionTests {

        @ParameterizedTest
        @EnumSource(TouchActionRequest.QuickActionType.class)
        void shouldCreateQuickActionForEveryType(TouchActionRequest.QuickActionType type) {
            TouchActionRequest.QuickAction quickAction = new TouchActionRequest.QuickAction(type);
            assertEquals(type, quickAction.action());
        }

        @Test
        void shouldThrowWhenActionIsNull() {
            assertThrows(NullPointerException.class, () -> new TouchActionRequest.QuickAction(null));
        }

        @Test
        void shouldSupportRecordEqualityAndToString() {
            TouchActionRequest.QuickAction qa1 = new TouchActionRequest.QuickAction(TouchActionRequest.QuickActionType.WEB_SEARCH);
            TouchActionRequest.QuickAction qa2 = new TouchActionRequest.QuickAction(TouchActionRequest.QuickActionType.WEB_SEARCH);
            TouchActionRequest.QuickAction qa3 = new TouchActionRequest.QuickAction(TouchActionRequest.QuickActionType.MUSIC_SEARCH);

            assertEquals(qa1, qa2);
            assertEquals(qa1.hashCode(), qa2.hashCode());
            assertNotEquals(qa1, qa3);
            assertTrue(qa1.toString().contains("WEB_SEARCH"));
        }
    }

    @Nested
    @DisplayName("TouchActionRequest.Shortcut tests")
    class ShortcutTests {

        @ParameterizedTest
        @EnumSource(TouchActionRequest.ShortcutType.class)
        void shouldCreateShortcutForEveryType(TouchActionRequest.ShortcutType type) {
            TouchActionRequest.Shortcut shortcut = new TouchActionRequest.Shortcut(type);
            assertEquals(type, shortcut.shortcut());
        }

        @Test
        void shouldThrowWhenShortcutIsNull() {
            assertThrows(NullPointerException.class, () -> new TouchActionRequest.Shortcut(null));
        }

        @Test
        void shouldSupportRecordEqualityAndToString() {
            TouchActionRequest.Shortcut sc1 = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.WEATHER);
            TouchActionRequest.Shortcut sc2 = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.WEATHER);
            TouchActionRequest.Shortcut sc3 = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.DJ_TIDAL);

            assertEquals(sc1, sc2);
            assertEquals(sc1.hashCode(), sc2.hashCode());
            assertNotEquals(sc1, sc3);
            assertTrue(sc1.toString().contains("WEATHER"));
        }
    }

    @Nested
    @DisplayName("TouchActionRequest.ModelControl tests")
    class ModelControlTests {

        @Test
        void shouldConstructValidModelControlAndStripWhitespace() {
            TouchActionRequest.ModelControl modelControl = new TouchActionRequest.ModelControl(
                    "  gpt-4o-mini  ",
                    TouchActionRequest.ModelOperation.LOAD
            );

            assertEquals("gpt-4o-mini", modelControl.modelId());
            assertEquals(TouchActionRequest.ModelOperation.LOAD, modelControl.operation());
        }

        @Test
        void shouldAcceptBoundariesForLength() {
            TouchActionRequest.ModelControl minModel = new TouchActionRequest.ModelControl("m", TouchActionRequest.ModelOperation.UNLOAD);
            assertEquals("m", minModel.modelId());

            String maxModelId = "m".repeat(256);
            TouchActionRequest.ModelControl maxModel = new TouchActionRequest.ModelControl(maxModelId, TouchActionRequest.ModelOperation.LOAD);
            assertEquals(maxModelId, maxModel.modelId());
        }

        @Test
        void shouldThrowWhenModelIdOrOperationIsNull() {
            assertThrows(NullPointerException.class, () ->
                    new TouchActionRequest.ModelControl(null, TouchActionRequest.ModelOperation.LOAD));

            assertThrows(NullPointerException.class, () ->
                    new TouchActionRequest.ModelControl("model-id", null));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "   ", "\t", "\n"})
        void shouldThrowWhenModelIdIsEmptyOrOnlyWhitespace(String invalidModelId) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                    new TouchActionRequest.ModelControl(invalidModelId, TouchActionRequest.ModelOperation.LOAD));
            assertEquals("Invalid model identifier", ex.getMessage());
        }

        @Test
        void shouldThrowWhenModelIdExceeds256Chars() {
            String oversizedId = "m".repeat(257);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                    new TouchActionRequest.ModelControl(oversizedId, TouchActionRequest.ModelOperation.LOAD));
            assertEquals("Invalid model identifier", ex.getMessage());
        }

        @ParameterizedTest
        @EnumSource(TouchActionRequest.ModelOperation.class)
        void shouldSupportAllOperations(TouchActionRequest.ModelOperation operation) {
            TouchActionRequest.ModelControl control = new TouchActionRequest.ModelControl("model", operation);
            assertEquals(operation, control.operation());
        }

        @Test
        void shouldSupportRecordEqualityAndToString() {
            TouchActionRequest.ModelControl mc1 = new TouchActionRequest.ModelControl("qwen", TouchActionRequest.ModelOperation.LOAD);
            TouchActionRequest.ModelControl mc2 = new TouchActionRequest.ModelControl(" qwen ", TouchActionRequest.ModelOperation.LOAD);
            TouchActionRequest.ModelControl mc3 = new TouchActionRequest.ModelControl("qwen", TouchActionRequest.ModelOperation.UNLOAD);

            assertEquals(mc1, mc2);
            assertEquals(mc1.hashCode(), mc2.hashCode());
            assertNotEquals(mc1, mc3);
            assertTrue(mc1.toString().contains("qwen"));
        }
    }

    @Nested
    @DisplayName("Sealed interface pattern matching tests")
    class SealedInterfaceTests {

        @Test
        void shouldExhaustivelyMatchAllSubtypes() {
            TouchActionRequest query = new TouchActionRequest.Query("test", TouchActionRequest.QueryContext.QUERY);
            TouchActionRequest quickAction = new TouchActionRequest.QuickAction(TouchActionRequest.QuickActionType.OPEN_FILE);
            TouchActionRequest shortcut = new TouchActionRequest.Shortcut(TouchActionRequest.ShortcutType.MCP_CATALOG);
            TouchActionRequest modelControl = new TouchActionRequest.ModelControl("model-1", TouchActionRequest.ModelOperation.LOAD);

            assertEquals("QUERY: test", describe(query));
            assertEquals("QUICK_ACTION: OPEN_FILE", describe(quickAction));
            assertEquals("SHORTCUT: MCP_CATALOG", describe(shortcut));
            assertEquals("MODEL: model-1/LOAD", describe(modelControl));
        }

        private String describe(TouchActionRequest request) {
            return switch (request) {
                case TouchActionRequest.Query q -> "QUERY: " + q.text();
                case TouchActionRequest.QuickAction qa -> "QUICK_ACTION: " + qa.action();
                case TouchActionRequest.Shortcut sc -> "SHORTCUT: " + sc.shortcut();
                case TouchActionRequest.ModelControl mc -> "MODEL: " + mc.modelId() + "/" + mc.operation();
            };
        }
    }
}
