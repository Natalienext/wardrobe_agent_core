package org.example.core.adapter.support;

/** Сценарий модели ({@code CORE_MODEL_SCRIPT}) для тестов процесса. */
public final class Script {

    public static final String SEARCH = call("c1", "wardrobe_search", "{}");
    public static final String GET_ITEM = call("c1", "wardrobe_get_item", "{\"id\":1}");
    public static final String ADD_ITEM = call("c2", "wardrobe_add_item", "{\"description\":\"Тренч бежевый\","
            + "\"type\":\"TRENCH\",\"colors\":[\"BEIGE\"],\"season\":\"UNIVERSAL\"}");
    public static final String SEND = call("c3", "outfit_send", "{\"text\":\"Тренч и белые кеды\"}");
    public static final String DONE = "{\"text\":\"Готово\",\"finish_reason\":\"stop\"," + usage() + "}";

    private Script() {
    }

    public static String of(String... replies) {
        return "{\"replies\":[" + String.join(",", replies) + "]}";
    }

    public static String call(String id, String tool, String arguments) {
        return "{\"calls\":[{\"id\":\"" + id + "\",\"name\":\"" + tool + "\",\"arguments\":" + arguments
                + "}],\"finish_reason\":\"tool_calls\"," + usage() + "}";
    }

    private static String usage() {
        return "\"usage\":{\"input\":100,\"output\":20,\"total\":120}";
    }
}
