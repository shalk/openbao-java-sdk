package io.github.shalk.openbao;

import org.junit.Test;

import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class JsonCodecTest {
    @Test
    public void acceptsExactly64ContainersAndIgnoresBracketsInStrings() throws Exception {
        StringBuilder brackets = new StringBuilder("quoted \" \\");
        for (int i = 0; i < 70; i++) {
            brackets.append("[{");
        }
        String text = brackets.append('\\').toString();
        Object value = true;
        for (int i = 0; i < 63; i++) {
            value = Collections.singletonList(value);
        }
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("text", text);
        data.put("nested", value);
        assertEquals(data, decode(JsonCodec.encode(data)));

        data.put("nested", Collections.singletonList(value));
        assertThrows(IllegalArgumentException.class, () -> JsonCodec.encode(data));
    }

    @Test
    public void rejects65ContainersEvenAfterAnEscapedBackslash() {
        // Root object plus 64 arrays. The preceding string ends with an escaped backslash.
        StringBuilder json = new StringBuilder("{\"text\":\"\\\\\",\"nested\":");
        for (int i = 0; i < 64; i++) {
            json.append('[');
        }
        json.append("true");
        for (int i = 0; i < 64; i++) {
            json.append(']');
        }
        json.append('}');
        OpenBaoException failure = assertThrows(OpenBaoException.class,
                () -> decode(json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals(OpenBaoException.Kind.RESPONSE_FORMAT, failure.getKind());
        assertEquals(200, failure.getStatusCode());
    }

    private static Map<String, Object> decode(byte[] bytes) throws OpenBaoException {
        return JsonCodec.decode(new HttpTransport.Response(200, bytes));
    }
}
