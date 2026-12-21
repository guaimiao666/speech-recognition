package com.smarteye.libspeech.multilingual.internal;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 多语种文本归一化器（纯 Java 实现，零第三方依赖）。
 * 处理拉丁重音折叠、德语 ß、俄语 ё、阿拉伯语变音符与字母变体、日语片假名转平假名、
 * 中文高频繁转简、泰语元音/声调符保留、标点与空白统一；
 * 严格避免对韩语 Hangul 音节与日语浊音假名（が/だ/ぱ 等）做全串 NFD 分解。
 */
final class MultilingualTextNormalizer {

    // 常用繁体 -> 简体映射表（覆盖高频唤醒词、命令词及日常用字）
    static final String TRAD_CHARS =
            "妳開錄結緊報關閉啟動視頻攝圖網絡連斷電話撥發訊設調節燈閃請問幫對講機語換轉進來點擊選擇確認刪儲檔記載傳輸測試詢檢監護衛號碼門鎖車導這個們為與從時間後裡裏樣實際現無線藍麥風頭鏡備統態錯誤敗識別喚掛靜暫繼續縮變綁軌跡標體國學會說聽見覺讓給經過還沒麼誰邊總應該當長強熱紅綠黃雙單萬億條張臺區業務專嚴臨舉義樂習書買賣雲產親僅優價儀兒兩興養寫軍農決準減劃創勝勞勢醫協廠壓參葉響團園圍場壞塊堅執處復夠奪獎婦媽審寬寶將尋層屬歲島幣師帳帶廣慶庫廢彈歸彙徵徹懷懸愛戰戶擴掃揚損搶搖擔據擠擬攔攜數敵術殺雜權極構欄歡氣濟溫滿濾漢潔潛濃濕營燒獨獲環畫異盤眾礦禮離種稱積穩窮競筆築簡範簽籌類糧約級紀紙紛納純組細終絕絲綜維緒練編緩纖纜羅罰聯職腦臉腳脫脈臟膠舊艙艦華著藥裝補製規覽觀觸計訂討訓議許論訪證評訴詞詩詳諸諾讀課談誼謀謂謝謹豐負財貢貧貨販貪貫責貴貸費貼貿賀資質賞賢賦購賽贊贈贏趕趨躍軒軟軸輕較輔輛輝輪轟辭辯運達違遙遠適遺邁邏鄰郵鄉釋針釣鈕鐵銀銅銘銷鋪錢錦鍋鍵鍾鎮鑑閒悶閘鬧聞閱闊隊陽陰陣階陸陳險隨隱隻雞難霧頁頂項順須預頑頒頓領顆題額顏願顧顯飛飯飲飾餘館馬駐駕駛驗驚髮魚鮮鳥鳴麵黨齊齒龍龜";
    static final String SIMP_CHARS =
            "你开录结紧报关闭启动视频摄图网络连断电话拨发讯设调节灯闪请问帮对讲机语换转进来点击选择确认删储档记载传输测试询检监护卫号码门锁车导这个们为与从时间后里里样实际现无线蓝麦风头镜备统态错误败识别唤挂静暂继续缩变绑轨迹标体国学会说听见觉让给经过还没么谁边总应该当长强热红绿黄双单万亿条张台区业务专严临举义乐习书买卖云产亲仅优价仪儿两兴养写军农决准减划创胜劳势医协厂压参叶响团园围场坏块坚执处复够夺奖妇妈审宽宝将寻层属岁岛币师帐带广庆库废弹归汇征彻怀悬爱战户扩扫扬损抢摇担据挤拟拦携数敌术杀杂权极构栏欢气济温满滤汉洁潜浓湿营烧独获环画异盘众矿礼离种称积稳穷竞笔筑简范签筹类粮约级纪纸纷纳纯组细终绝丝综维绪练编缓纤缆罗罚联职脑脸脚脱脉脏胶旧舱舰华着药装补制规览观触计订讨训议许论访证评诉词诗详诸诺读课谈谊谋谓谢谨丰负财贡贫货贩贪贯责贵贷费贴贸贺资质赏贤赋购赛赞赠赢赶趋跃轩软轴轻较辅辆辉轮轰辞辩运达违遥远适遗迈逻邻邮乡释针钓钮铁银铜铭销铺钱锦锅键钟镇鉴闲闷闸闹闻阅阔队阳阴阵阶陆陈险随隐只鸡难雾页顶项顺须预顽颁顿领颗题额颜愿顾显飞饭饮饰余馆马驻驾驶验惊发鱼鲜鸟鸣面党齐齿龙龟";

    private static final Map<Integer, Character> TRAD_TO_SIMP = new HashMap<>(TRAD_CHARS.length() * 2);

    static {
        int len = Math.min(TRAD_CHARS.length(), SIMP_CHARS.length());
        for (int i = 0; i < len; i++) {
            char trad = TRAD_CHARS.charAt(i);
            char simp = SIMP_CHARS.charAt(i);
            if (trad != simp) {
                TRAD_TO_SIMP.put((int) trad, simp);
            }
        }
    }

    static final class NormalizedText {
        final String spaced;
        final String compact;

        NormalizedText(String spaced, String compact) {
            this.spaced = spaced;
            this.compact = compact;
        }
    }

    private MultilingualTextNormalizer() {
    }

    static NormalizedText normalize(String input) {
        if (input == null || input.trim().isEmpty()) {
            return new NormalizedText("", "");
        }
        String s = Normalizer.normalize(input.trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastSpace = true;

        int n = s.length();
        for (int i = 0; i < n; ) {
            int cp = s.codePointAt(i);
            int charLen = Character.charCount(cp);
            i += charLen;

            // 德语 sharp-s
            if (cp == 0x00DF) {
                sb.append("ss");
                lastSpace = false;
                continue;
            }
            // 俄语 ё -> е
            if (cp == 0x0451) {
                sb.append('\u0435');
                lastSpace = false;
                continue;
            }
            // 阿拉伯语变音符 / 拉长符直接跳过
            if (isArabicDiacriticOrTatweel(cp)) {
                continue;
            }
            // 阿拉伯语常见等价字母归一化
            int mappedArabic = mapArabicVariant(cp);
            if (mappedArabic != 0) {
                sb.append((char) mappedArabic);
                lastSpace = false;
                continue;
            }
            // 日语片假名 (U+30A1..U+30F6) -> 平假名 (U+3041..U+3096)
            if (cp >= 0x30A1 && cp <= 0x30F6) {
                sb.append((char) (cp - 0x60));
                lastSpace = false;
                continue;
            }
            // 仅对拉丁字符区执行 NFD 剥离音标，防止破坏韩语音节与日语浊音/半浊音假名
            if (isLatinExtendedOrBasic(cp)) {
                String decomposed = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFD);
                for (int j = 0; j < decomposed.length(); ) {
                    int dcp = decomposed.codePointAt(j);
                    int dLen = Character.charCount(dcp);
                    j += dLen;
                    if (Character.getType(dcp) == Character.NON_SPACING_MARK) {
                        continue;
                    }
                    if (Character.isLetterOrDigit(dcp)) {
                        sb.appendCodePoint(dcp);
                        lastSpace = false;
                    }
                }
                continue;
            }
            // 中文高频繁体 -> 简体归一化
            Character simp = TRAD_TO_SIMP.get(cp);
            if (simp != null) {
                sb.append(simp.charValue());
                lastSpace = false;
                continue;
            }
            // 泰语组合元音/声调符（U+0E30..U+0E4E）保留，避免丢失关键音节信息
            if (cp >= 0x0E30 && cp <= 0x0E4E) {
                sb.appendCodePoint(cp);
                lastSpace = false;
                continue;
            }
            // 保留其他语种的字母、数字、日语浊音/长音符号与韩语/CJK 字符
            if (Character.isLetterOrDigit(cp) || cp == 0x30FC) {
                sb.appendCodePoint(cp);
                lastSpace = false;
                continue;
            }
            // 其余独立组合音标直接忽略；标点/空白折叠为单空格
            if (Character.getType(cp) == Character.NON_SPACING_MARK) {
                continue;
            }
            if (!lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }

        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
            sb.setLength(sb.length() - 1);
        }
        String spaced = sb.toString();
        String compact = spaced.replace(" ", "");
        return new NormalizedText(spaced, compact);
    }

    private static boolean isLatinExtendedOrBasic(int cp) {
        return (cp >= 0x0080 && cp <= 0x024F) || (cp >= 0x1E00 && cp <= 0x1EFF);
    }

    private static boolean isArabicDiacriticOrTatweel(int cp) {
        return cp == 0x0640
                || (cp >= 0x064B && cp <= 0x065F)
                || cp == 0x0670
                || (cp >= 0x06D6 && cp <= 0x06ED);
    }

    private static int mapArabicVariant(int cp) {
        switch (cp) {
            case 0x0623: // أ
            case 0x0625: // إ
            case 0x0622: // آ
            case 0x0671: // ٱ
                return 0x0627; // ا
            case 0x0629: // ة
                return 0x0647; // ه
            case 0x0649: // ى
                return 0x064A; // ي
            case 0x0624: // ؤ
                return 0x0648; // و
            case 0x0626: // ئ
                return 0x064A; // ي
            default:
                return 0;
        }
    }

    /** 判断文本是否主要由无空格连写脚本（中/日/韩/泰）组成。 */
    static boolean isContinuousScript(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int continuous = 0;
        int total = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                continue;
            }
            total++;
            if (isContinuousScriptChar(cp)) {
                continuous++;
            }
        }
        return total > 0 && continuous * 2 >= total;
    }

    private static boolean isContinuousScriptChar(int cp) {
        return (cp >= 0x0E00 && cp <= 0x0E7F) // Thai
                || (cp >= 0x3040 && cp <= 0x30FF) // Hiragana / Katakana
                || (cp >= 0x3400 && cp <= 0x4DBF) // CJK Ext A
                || (cp >= 0x4E00 && cp <= 0x9FFF) // CJK Unified
                || (cp >= 0xF900 && cp <= 0xFAFF) // CJK Compatibility
                || (cp >= 0xAC00 && cp <= 0xD7AF); // Hangul Syllables
    }
}
