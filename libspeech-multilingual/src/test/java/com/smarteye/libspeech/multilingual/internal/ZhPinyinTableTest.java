package com.smarteye.libspeech.multilingual.internal;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class ZhPinyinTableTest {

    private static ZhPinyinTable table;

    @BeforeClass
    public static void loadTable() throws IOException {
        table = loadDefaultTable();
    }

    static ZhPinyinTable loadDefaultTable() throws IOException {
        File f = new File("src/main/assets/" + ZhPinyinTable.DEFAULT_ASSET_PATH);
        if (!f.exists()) {
            f = new File("libspeech-multilingual/src/main/assets/" + ZhPinyinTable.DEFAULT_ASSET_PATH);
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            return ZhPinyinTable.loadFromStream(fis);
        }
    }

    @Test
    public void convertsRealChineseHomophonesToIdenticalPlainPinyin() {
        ZhPinyinTable.PinyinSequence targetWakeup = table.convert("你好助手");
        assertNotNull(targetWakeup);
        assertEquals("ni hao zhu shou", targetWakeup.plainSpaced);
        assertEquals("ni hao zhu shou", table.convert("你好著手").plainSpaced);
        assertEquals("ni hao zhu shou", table.convert("你好住手").plainSpaced);

        ZhPinyinTable.PinyinSequence targetCmd = table.convert("开始录像");
        assertNotNull(targetCmd);
        assertEquals("kai shi lu xiang", targetCmd.plainSpaced);
        assertEquals("kai shi lu xiang", table.convert("開始路向").plainSpaced);
        assertEquals("kai shi lu xiang", table.convert("开始路向").plainSpaced);
    }

    @Test
    public void convertsFuzzyAndWakeupAliasesCleanly() {
        ZhPinyinTable.PinyinSequence seq = table.convert("開始如何向");
        assertNotNull(seq);
        assertEquals("kai si lu he xian", seq.fuzzySpaced);
        assertEquals("kai si lu xian", table.convert("开始录像").fuzzySpaced);

        assertEquals("ni hao xiao an", table.convert("你好小安").plainSpaced);
        assertEquals("ni hao xiao ai", table.convert("你好小艾").plainSpaced);
        assertEquals("ni hao xiao ai", table.convert("你好小欸").plainSpaced);
    }

    @Test
    public void returnsNullForNonCjkText() {
        assertNull(table.convert("start recording"));
    }
}
