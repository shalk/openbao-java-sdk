package io.github.shalk.openbao;

import com.eclipsesource.json.Json;
import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.eclipsesource.json.ParseException;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class JsonCodec {
    private static final int MAX_DEPTH = 64;
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");

    private JsonCodec() { }

    static byte[] encode(Map<String, ?> body) {
        String json = toJson(body, 0).toString();
        try {
            ByteBuffer buffer = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(json));
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("JSON contains malformed Unicode");
        }
    }

    static Map<String, Object> decode(HttpTransport.Response response) throws OpenBaoException {
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body)).toString();
            checkNestingDepth(json, response.status);
            return object(fromJson(Json.parse(json)), response.status);
        } catch (CharacterCodingException | ParseException | NumberFormatException e) {
            throw invalidResponse(response.status);
        }
    }

    // Check depth before entering the upstream recursive parser. That parser handles JSON syntax.
    private static void checkNestingDepth(String json, int status) throws OpenBaoException {
        boolean inString = false;
        int depth = 0;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++; // The next character is escaped and cannot close the string.
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                if (++depth > MAX_DEPTH) {
                    throw invalidResponse(status);
                }
            } else if (c == '}' || c == ']') {
                if (--depth < 0) {
                    throw invalidResponse(status);
                }
            }
        }
    }

    @SuppressWarnings("unchecked") // All decoded objects are produced by fromJson.
    static Map<String, Object> object(Object value, int status) throws OpenBaoException {
        if (!(value instanceof Map<?, ?>)) {
            throw invalidResponse(status);
        }
        return (Map<String, Object>) value;
    }

    static OpenBaoException invalidResponse(int status) {
        return new OpenBaoException(OpenBaoException.Kind.RESPONSE_FORMAT, status, "Invalid JSON response");
    }

    private static JsonValue toJson(Object value, int depth) {
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            if (depth >= MAX_DEPTH) {
                throw new IllegalArgumentException("JSON exceeds nesting limit");
            }
            if (value instanceof Map<?, ?>) {
                JsonObject object = new JsonObject();
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                    if (!(entry.getKey() instanceof String)) {
                        throw new IllegalArgumentException("JSON object keys must be strings");
                    }
                    object.add((String) entry.getKey(), toJson(entry.getValue(), depth + 1));
                }
                return object;
            }
            JsonArray array = new JsonArray();
            for (Object item : (List<?>) value) {
                array.add(toJson(item, depth + 1));
            }
            return array;
        }
        if (value == null) {
            return Json.NULL;
        }
        if (value instanceof String) {
            return Json.value((String) value);
        }
        if (value instanceof Boolean) {
            return Json.value((Boolean) value);
        }
        if (value instanceof Number) {
            String number = value.toString();
            if (number == null || !NUMBER.matcher(number).matches()) {
                throw new IllegalArgumentException("Expected a finite JSON number");
            }
            return Json.parse(number);
        }
        throw new IllegalArgumentException("Unsupported JSON value type");
    }

    private static Object fromJson(JsonValue value) {
        if (value.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (JsonObject.Member member : value.asObject()) {
                map.put(member.getName(), fromJson(member.getValue()));
            }
            return Collections.unmodifiableMap(map);
        }
        if (value.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonValue item : value.asArray()) {
                list.add(fromJson(item));
            }
            return Collections.unmodifiableList(list);
        }
        if (value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return new BigDecimal(value.toString());
        }
        return value.isBoolean() ? value.asBoolean() : value.asString();
    }
}
