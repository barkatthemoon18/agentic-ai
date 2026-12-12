package com.fuad.presentation.touch;

import java.util.Objects;

public sealed interface TouchActionRequest permits TouchActionRequest.Query, TouchActionRequest.QuickAction,
        TouchActionRequest.Shortcut, TouchActionRequest.ModelControl {

    enum QueryContext {
        QUERY,
        MEDIA,
        FILES,
        SYSTEM
    }

    enum QuickActionType {
        WEB_SEARCH,
        MUSIC_SEARCH,
        OPEN_FILE,
        OPEN_APPLICATION
    }

    enum ShortcutType {
        WEATHER,
        DJ_TIDAL,
        MCP_CATALOG
    }

    enum ModelOperation {
        LOAD,
        UNLOAD
    }

    record Query(String text, QueryContext context) implements TouchActionRequest {
        public Query {
            Objects.requireNonNull(text);
            Objects.requireNonNull(context);

            text = text.strip();
            if (text.isEmpty() || text.length() > 8192) {
                throw new IllegalArgumentException("Query length must be between 1 and 8192");
            }
        }
    }

    record QuickAction(QuickActionType action) implements TouchActionRequest {
        public QuickAction {
            Objects.requireNonNull(action);
        }
    }

    record Shortcut(ShortcutType shortcut) implements TouchActionRequest {
        public Shortcut {
            Objects.requireNonNull(shortcut);
        }
    }

    record ModelControl(String modelId, ModelOperation operation) implements TouchActionRequest {
        public ModelControl {
            Objects.requireNonNull(modelId);
            Objects.requireNonNull(operation);

            modelId = modelId.strip();
            if (modelId.isEmpty() || modelId.length() > 256) {
                throw new IllegalArgumentException("Invalid model identifier");
            }
        }
    }
}
