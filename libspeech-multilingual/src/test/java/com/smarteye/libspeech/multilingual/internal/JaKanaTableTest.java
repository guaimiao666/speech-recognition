package com.smarteye.libspeech.multilingual.internal;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class JaKanaTableTest {

    private static JaKanaTable table;

    @BeforeClass
    public static void loadTable() throws IOException {
        table = loadDefaultTable();
    }

    static JaKanaTable loadDefaultTable() throws IOException {
        File f = new File("src/main/assets/" + JaKanaTable.DEFAULT_ASSET_PATH);
        if (!f.exists()) {
            f = new File("libspeech-multilingual/src/main/assets/" + JaKanaTable.DEFAULT_ASSET_PATH);
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            return JaKanaTable.loadFromStream(fis);
        }
    }

    @Test
    public void convertsJapaneseCommandsAndHomophonesToHiragana() {
        assertEquals("ろくがかいし", convertNormalized("録画開始"));
        assertEquals("ろくろかいし", convertNormalized("六ろ開始"));
        assertEquals("ろくがかいし", convertNormalized("六画開始"));
        assertEquals("ろくがていし", convertNormalized("録画停止"));
        assertEquals("こんにちは", convertNormalized("今日は"));
        assertEquals("しゃしんおとって", convertNormalized("写真を撮って"));
        assertEquals("ろくがおはじめて", convertNormalized("録画を始めて"));
        assertEquals("ろくがおとめて", convertNormalized("録画を止めて"));
        assertEquals("きんきゅうあらーむ", convertNormalized("緊急アラーム"));
    }

    @Test
    public void convertsSimplifiedCharsAfterTextNormalization() {
        assertEquals("ろくがかいし", convertNormalized("录画开始"));
        assertEquals("かいし", convertNormalized("开始"));
        assertEquals("ろくぞう", convertNormalized("录像"));
        assertEquals("きんきゅう", convertNormalized("紧急"));
    }

    @Test
    public void returnsNullForPureAsciiText() {
        assertNull(table.convert("startrecording"));
    }

    private static String convertNormalized(String raw) {
        MultilingualTextNormalizer.NormalizedText norm = MultilingualTextNormalizer.normalize(raw);
        JaKanaTable.KanaSequence seq = table.convert(norm.compact);
        assertNotNull("Expected KanaSequence for: " + raw, seq);
        return seq.plainKana;
    }
}
