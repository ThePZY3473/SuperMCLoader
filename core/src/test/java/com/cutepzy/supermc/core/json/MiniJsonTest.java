package com.cutepzy.supermc.core.json;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MiniJsonTest {
    @Test
    void parsesAndRoundTrips() {
        String src = "{\"a\":1,\"b\":[true,null,\"x\\n\\u4e2d\"],\"c\":{\"d\":1.5}}";
        Object v = MiniJson.parse(src);
        Map<String, Object> obj = MiniJson.asMap(v);
        assertNotNull(obj);
        assertEquals(1L, obj.get("a"));
        List<Object> list = MiniJson.asList(obj.get("b"));
        assertNotNull(list);
        assertEquals(Boolean.TRUE, list.get(0));
        assertNull(list.get(1));
        assertEquals("x\n中", list.get(2));
        assertEquals(1.5, MiniJson.asMap(obj.get("c")).get("d"));

        String out = MiniJson.stringify(obj);
        assertEquals(obj, MiniJson.asMap(MiniJson.parse(out)));
        assertTrue(MiniJson.stringify(obj, true).contains("\n"));
    }

    @Test
    void rejectsBadJson() {
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{"));
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{\"a\":1} extra"));
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("{\"a\":}"));
    }

    @Test
    void escapesControlChars() {
        String s = MiniJson.stringify("a\"b\\c\n\u0001");
        assertEquals("a\"b\\c\n\u0001", MiniJson.parse(s));
    }
}
