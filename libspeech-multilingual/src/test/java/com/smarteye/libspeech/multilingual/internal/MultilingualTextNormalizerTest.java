package com.smarteye.libspeech.multilingual.internal;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MultilingualTextNormalizerTest {

    @Test
    public void normalizesLatinDiacriticsGermanAndPunctuation() {
        MultilingualTextNormalizer.NormalizedText es =
                MultilingualTextNormalizer.normalize("¿Iniciar grabación!");
        assertEquals("iniciar grabacion", es.spaced);

        MultilingualTextNormalizer.NormalizedText fr =
                MultilingualTextNormalizer.normalize("Arrêter la caméra.");
        assertEquals("arreter la camera", fr.spaced);

        MultilingualTextNormalizer.NormalizedText de =
                MultilingualTextNormalizer.normalize("Große Straße öffnen!");
        assertEquals("grosse strasse offnen", de.spaced);
    }

    @Test
    public void normalizesRussianYo() {
        MultilingualTextNormalizer.NormalizedText ru =
                MultilingualTextNormalizer.normalize("Включить съёмку!");
        assertEquals("включить съемку", ru.spaced);
    }

    @Test
    public void normalizesArabicDiacriticsTatweelAndVariants() {
        MultilingualTextNormalizer.NormalizedText ar =
                MultilingualTextNormalizer.normalize("إِلْتِقَاطُ صُورَةٍ، أَخْذُـها؟");
        assertEquals("التقاط صوره اخذها", ar.spaced);
        assertEquals("التقاطصورهاخذها", ar.compact);
    }

    @Test
    public void normalizesJapaneseKatakanaToHiraganaAndPreservesDakuten() {
        MultilingualTextNormalizer.NormalizedText ja =
                MultilingualTextNormalizer.normalize("ガメラ・アラーム！");
        assertEquals("がめら あらーむ", ja.spaced);
        assertEquals("がめらあらーむ", ja.compact);
    }

    @Test
    public void preservesKoreanHangulSyllablesWithoutDecomposition() {
        MultilingualTextNormalizer.NormalizedText ko =
                MultilingualTextNormalizer.normalize("사진 찍어주세요!");
        assertEquals("사진 찍어주세요", ko.spaced);
        assertEquals("사진찍어주세요", ko.compact);
        assertTrue(MultilingualTextNormalizer.isContinuousScript(ko.spaced));
        assertFalse(MultilingualTextNormalizer.isContinuousScript("start recording"));
    }

    @Test
    public void tradToSimpTableLengthsMatch() {
        assertEquals(
                MultilingualTextNormalizer.TRAD_CHARS.length(),
                MultilingualTextNormalizer.SIMP_CHARS.length());
    }

    @Test
    public void normalizesTraditionalChineseToSimplified() {
        assertEquals("你好助手", MultilingualTextNormalizer.normalize("妳好助手").compact);
        assertEquals("开始录像", MultilingualTextNormalizer.normalize("開始錄像！").compact);
        assertEquals("结束录像", MultilingualTextNormalizer.normalize("結束錄像。").compact);
        assertEquals("紧急报警", MultilingualTextNormalizer.normalize("緊急報警").compact);
        assertTrue(MultilingualTextNormalizer.isContinuousScript("你好助手"));
    }

    @Test
    public void preservesThaiMarksAndDetectsContinuousScript() {
        MultilingualTextNormalizer.NormalizedText th =
                MultilingualTextNormalizer.normalize("เริ่มบันทึก!");
        assertEquals("เริ่มบันทึก", th.compact);
        assertTrue(MultilingualTextNormalizer.isContinuousScript(th.spaced));
    }
}
