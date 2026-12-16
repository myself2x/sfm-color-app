package kr.sfm.color.color

/**
 * Approximate Korean systematic colour name (KS A 0011 style: modifier + basic colour).
 * Rules are tuned on CIELAB(D50) lightness, chroma and hue; shown in the app as "근사".
 */
object KsColorName {

    private fun baseHue(h: Double, l: Double): String = when {
        h >= 357 || h < 48 -> "빨강"
        h < 75 -> "주황"
        h < 105 -> "노랑"
        h < 135 -> "연두"
        h < 170 -> "초록"
        h < 215 -> "청록"
        h < 300 -> if (l < 35 && h >= 250) "남색" else "파랑"
        h < 330 -> "보라"
        else -> "자주"
    }

    private fun tint(base: String, h: Double): String = when (base) {
        "빨강", "분홍", "자주" -> "붉은"
        "주황", "노랑", "갈색", "올리브" -> "노란"
        "연두" -> if (h < 115) "노란" else "초록빛"
        "초록" -> "초록빛"
        "청록", "파랑", "남색" -> "푸른"
        else -> "보랏빛"
    }

    /** Basic colour family only (for family-mismatch checks later). */
    fun family(lab: Lab): String {
        val name = of(lab)
        return name.substringAfterLast(' ')
    }

    fun of(lab: Lab): String {
        val l = lab.l
        val c = lab.chroma
        val h = lab.hue
        if (c < 4.5) {
            return when {
                l >= 90 -> "하양"
                l >= 75 -> "밝은 회색"
                l >= 45 -> "회색"
                l >= 22 -> "어두운 회색"
                else -> "검정"
            }
        }
        var base = baseHue(h, l)
        if ((base == "빨강" || base == "자주") && l >= 65 && c < 60) {
            base = "분홍"
        } else if ((base == "빨강" || base == "주황") && l < 55 && c >= 12 && c < 70 && h >= 20 && h < 75) {
            base = "갈색"
        } else if (base == "노랑" && h < 80 && l < 55 && c >= 12 && c < 70) {
            base = "갈색"
        } else if (h >= 85 && h < 130 && l < 55 && c >= 12) {
            base = "올리브"
        }
        if (c < 12) {
            val t = tint(base, h)
            return when {
                l >= 85 -> "$t 하양"
                l >= 22 -> "$t 회색"
                else -> "$t 검정"
            }
        }
        val modifier = when {
            c >= 55 -> when {
                l >= 78 -> "밝은"
                l >= 45 -> "선명한"
                else -> "진한"
            }
            c >= 30 -> when {
                l >= 80 -> "연한"
                l >= 60 -> "흐린"
                l >= 40 -> "탁한"
                else -> "어두운"
            }
            else -> when {
                l >= 75 -> "연한"
                l >= 45 -> "탁한"
                else -> "어두운"
            }
        }
        return "$modifier $base"
    }
}
