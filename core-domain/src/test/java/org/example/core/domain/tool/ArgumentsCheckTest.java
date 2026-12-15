package org.example.core.domain.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class ArgumentsCheckTest {

    private static final ToolSchema ITEM = new ToolSchema("wardrobe_add_item", "", Map.of("type", "object",
            "properties", Map.of("description", Map.of("type", "string"),
                    "colors", Map.of("type", "array", "items", Map.of("type", "string")),
                    "season", Map.of("type", List.of("string", "null"))),
            "required", List.of("description", "colors")));

    private static Optional<String> check(String type, Object value) {
        Map<String, Object> arguments = new HashMap<>();
        arguments.put("x", value);
        return ArgumentsCheck.mismatch(new ToolSchema("t", "", Map.of("properties",
                Map.of("x", Map.of("type", type)))), arguments);
    }

    @Test
    void missingRequiredFieldIsNamed() {
        assertThat(ArgumentsCheck.mismatch(ITEM, Map.of("description", "тренч"))).contains("colors is required");
        assertThat(ArgumentsCheck.mismatch(ITEM, Map.of("description", "тренч", "colors", List.of("BEIGE"))))
                .isEmpty();
    }

    @Test
    void nullIsTheSameAsMissing() {
        Map<String, Object> arguments = new HashMap<>(Map.of("description", "тренч", "colors", List.of("BEIGE")));
        arguments.put("season", null);
        assertThat(ArgumentsCheck.mismatch(ITEM, arguments)).isEmpty();
        arguments.put("colors", null);
        assertThat(ArgumentsCheck.mismatch(ITEM, arguments)).contains("colors is required");
    }

    @Test
    void mistypedFieldIsNamed() {
        assertThat(ArgumentsCheck.mismatch(ITEM, Map.of("description", "тренч", "colors", "BEIGE")))
                .contains("colors must be array");
        assertThat(ArgumentsCheck.mismatch(ITEM, Map.of("description", "тренч", "colors", List.of("BEIGE", 7))))
                .contains("colors[1] must be string");
        assertThat(ArgumentsCheck.mismatch(ITEM, Map.of("description", "тренч", "colors", List.of(), "season", 1)))
                .contains("season must be string or null");
    }

    @Test
    void everyJsonTypeIsChecked() {
        Map<String, Object> valid = Map.of("string", "a", "array", List.of(), "number", 1.5, "integer", 5,
                "boolean", true, "object", Map.of());

        valid.forEach((type, value) -> assertThat(check(type, value)).as(type).isEmpty());
        assertThat(Arrays.asList(check("string", 5), check("number", "5"), check("integer", 5.5),
                check("boolean", "true"), check("object", List.of()))).allMatch(Optional::isPresent);
        assertThat(check("integer", 5.0)).isEmpty();
    }

    @Test
    void valueOutsideEnumIsNamedWithAllowedValues() {
        Map<String, Object> season = Map.of("type", "string", "enum", List.of("SUMMER", "WINTER"));
        ToolSchema search = new ToolSchema("wardrobe_search", "", Map.of("properties", Map.of("season", season,
                "excludeSeason", Map.of("type", "array", "items", season))));

        assertThat(ArgumentsCheck.mismatch(search, Map.of("season", "SPRING")))
                .contains("season must be one of: SUMMER, WINTER");
        assertThat(ArgumentsCheck.mismatch(search, Map.of("excludeSeason", List.of("SUMMER", "UNIVERSAL"))))
                .contains("excludeSeason[1] must be one of: SUMMER, WINTER");
        assertThat(ArgumentsCheck.mismatch(search, Map.of("season", "SUMMER", "excludeSeason", List.of("WINTER"))))
                .isEmpty();
        Map<String, Object> absent = new HashMap<>();
        absent.put("season", null);
        assertThat(ArgumentsCheck.mismatch(search, absent)).isEmpty();
    }

    @Test
    void schemaWithoutTypesAllowsAnything() {
        assertThat(ArgumentsCheck.mismatch(new ToolSchema("t", "", Map.of()), Map.of("x", 1))).isEmpty();
        assertThat(ArgumentsCheck.mismatch(ITEM, Map.of("description", "а", "colors", List.of(), "extra", 1)))
                .isEmpty();
    }
}
