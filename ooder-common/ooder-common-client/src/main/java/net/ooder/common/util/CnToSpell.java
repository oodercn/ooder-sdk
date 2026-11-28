/**
 * $RCSfile: CnToSpell.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.common.util;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;
import net.sourceforge.pinyin4j.format.exception.BadHanyuPinyinOutputFormatCombination;

public class CnToSpell {

    public static String getFirstSpell(String chinese) {
	return getShortSpell(chinese);
    }

    /**
     * get short spell of chinese
     * 
     * @param chinese
     * @return
     */
    public static String getShortSpell(String chinese) {
	StringBuffer pybf = new StringBuffer();
	char[] arr = chinese.toCharArray();
	HanyuPinyinOutputFormat defaultFormat = getOutputFormat();
	for (int i = 0; i < arr.length; i++) {
	    // do not convert ascii character
	    if (arr[i] > 128) {
		try {
		    String[] _t = PinyinHelper.toHanyuPinyinStringArray(arr[i], defaultFormat);
		    if (_t != null && _t.length != 0) {
			pybf.append((_t[0] != null && _t[0].trim().length() > 1) ? _t[0].charAt(0) : "");
		    } else {
			pybf.append(arr[i]);
		    }
		} catch (BadHanyuPinyinOutputFormatCombination e) {
		    e.printStackTrace();
		}
	    } else {
		pybf.append(arr[i]);
	    }
	}
	return pybf.toString();

    }

    /**
     * get full spell of chinese
     * 
     * @param chinese
     * @return
     */
    public static String getFullSpell(String chinese) {
	StringBuffer pybf = new StringBuffer();
	char[] arr = chinese.toCharArray();
	HanyuPinyinOutputFormat defaultFormat = getOutputFormat();
	for (int i = 0; i < arr.length; i++) {
	    // do not convert ascii character
	    if (arr[i] > 128) {
		try {
		    String[] strArray = PinyinHelper.toHanyuPinyinStringArray(arr[i], defaultFormat);
		    if (strArray != null && strArray.length != 0) {
			pybf.append(strArray[0]);
		    } else {
			pybf.append(arr[i]);
		    }
		} catch (BadHanyuPinyinOutputFormatCombination e) {
		    e.printStackTrace();
		}
	    } else {
		pybf.append(arr[i]);
	    }
	}
	return pybf.toString();

    }

    private static HanyuPinyinOutputFormat getOutputFormat() {
	HanyuPinyinOutputFormat defaultFormat = new HanyuPinyinOutputFormat();
	defaultFormat.setCaseType(HanyuPinyinCaseType.LOWERCASE);
	defaultFormat.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
	defaultFormat.setVCharType(HanyuPinyinVCharType.WITH_V);
	return defaultFormat;
    }

    /**
     * 智能拼音转换：全拼不超过阈值时返回全拼PascalCase，超过则降级为简拼PascalCase。
     * 适用于模块名、类名等需要可读性且不能过长的场景。
     *
     * @param chinese 中文字符串
     * @param maxLength 全拼最大长度阈值，超过则降级为简拼（推荐20）
     * @return PascalCase模块名
     */
    public static String getSmartSpell(String chinese, int maxLength) {
	if (chinese == null || chinese.trim().isEmpty()) return "";
	String fullSpell = getFullSpell(chinese);
	if (fullSpell == null || fullSpell.isEmpty()) return "";
	if (fullSpell.length() <= maxLength) {
	    return toPascalCase(fullSpell);
	}
	// 全拼过长，降级为简拼
	String shortSpell = getShortSpell(chinese);
	if (shortSpell == null || shortSpell.isEmpty()) {
	    // 简拼也失败，截断全拼
	    return toPascalCase(fullSpell.substring(0, maxLength));
	}
	// ★ 关键修复：简拼结果也要限制长度，避免100+字符的caption生成100+字母的简拼
	String pascalShort = toPascalCase(shortSpell);
	if (pascalShort.length() > maxLength) {
	    pascalShort = pascalShort.substring(0, maxLength);
	}
	return pascalShort;
    }

    /**
     * 智能拼音转换（默认阈值20字符）
     */
    public static String getSmartSpell(String chinese) {
	return getSmartSpell(chinese, 20);
    }

    private static String toPascalCase(String input) {
	if (input == null || input.isEmpty()) return "";
	StringBuilder sb = new StringBuilder();
	boolean capitalizeNext = true;
	for (char c : input.toCharArray()) {
	    if (Character.isLetterOrDigit(c)) {
		if (capitalizeNext) {
		    sb.append(Character.toUpperCase(c));
		    capitalizeNext = false;
		} else {
		    sb.append(c);
		}
	    } else {
		capitalizeNext = true;
	    }
	}
	return sb.toString();
    }
}
