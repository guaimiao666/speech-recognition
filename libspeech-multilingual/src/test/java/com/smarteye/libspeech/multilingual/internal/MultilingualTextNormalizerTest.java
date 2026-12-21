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
}
