package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AiContractsV49Test {
    @Test
    void allPromptSchemasDeclareClosedObjectContracts() throws Exception {
        var json = JsonMapper.builder().build();
        var names = List.of("daily-selection-v47", "partial-selection-v49", "trip-preparation-v46",
                "chat-proposal-v49", "packing-v49", "weather-advice-v49");
        for (String name : names) {
            var root = json.readTree(Files.readString(Path.of("docs/ai-contracts/" + name + ".schema.json")));
            assertEquals("object", root.get("type").asText(), name);
            assertFalse(root.get("additionalProperties").asBoolean(), name);
            assertTrue(root.get("properties").isObject(), name);
            assertTrue(root.get("required").isArray(), name);
            for (var required : root.get("required")) assertTrue(root.get("properties").has(required.asText()), name);
        }
    }
}
