package io.github.schematiclibrary.game;

/**
 * Literal rules of the game's logic assembler (LAssembler.var/parseDouble/unescape).
 * A token that is not a literal names a variable, which starts as null in the game.
 */
public final class LogicLiterals {
    private LogicLiterals() { }

    /** Returns the numeric constant for a token, or null when the game reads it as a variable name. */
    public static Double number(String token) {
        double value = parse(token);
        if (Double.isNaN(value)) return null;
        return Double.isInfinite(value) ? 0d : value;
    }

    /** Decodes only \n, \", \\ and \\uXXXX in a string literal's contents (quotes already removed). */
    public static String unescape(String text) {
        if (text.indexOf('\\') < 0) return text;
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                if (next == 'n') { out.append('\n'); i++; continue; }
                if (next == '"' || next == '\\') { out.append(next); i++; continue; }
                if (next == 'u' && i + 5 < text.length()) {
                    try {
                        out.append((char)Integer.parseInt(text.substring(i + 2, i + 6), 16));
                        i += 5;
                        continue;
                    } catch (NumberFormatException ignored) {
                        // The game would fail to assemble; keep the text as written.
                    }
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    /** LAssembler.parseDouble: NaN means "not a number literal". */
    static double parse(String symbol) {
        if (symbol.isEmpty() || !numberStart(symbol.charAt(0))) return Double.NaN;
        if (symbol.startsWith("0b")) return unsignedDigits(false, symbol, true, 2);
        if (symbol.startsWith("+0b")) return unsignedDigits(false, symbol, true, 3);
        if (symbol.startsWith("-0b")) return unsignedDigits(true, symbol, true, 3);
        if (symbol.startsWith("0x")) return unsignedDigits(false, symbol, false, 2);
        if (symbol.startsWith("+0x")) return unsignedDigits(false, symbol, false, 3);
        if (symbol.startsWith("-0x")) return unsignedDigits(true, symbol, false, 3);
        if (symbol.startsWith("%[") && symbol.endsWith("]") && symbol.length() > 3) {
            var named = GameColors.rgba(symbol.substring(2, symbol.length() - 1));
            if (named.isEmpty()) return Double.NaN;
            long rgba = named.getAsLong();
            return colorBits((int)(rgba >>> 24) & 255, (int)(rgba >>> 16) & 255,
                (int)(rgba >>> 8) & 255, (int)rgba & 255);
        }
        if (symbol.startsWith("%") && (symbol.length() == 7 || symbol.length() == 9)) {
            return colorBits((int)arcLong(symbol, 16, 1, 3, 0), (int)arcLong(symbol, 16, 3, 5, 0),
                (int)arcLong(symbol, 16, 5, 7, 0),
                symbol.length() == 9 ? (int)arcLong(symbol, 16, 7, 9, 0) : 255);
        }
        return arcDouble(symbol);
    }

    private static boolean numberStart(char c) {
        return c >= '0' && c <= '9' || c == '.' || c == '-' || c == '+' || c == '%';
    }

    /** Unsigned hex/binary digits; more digits than fit in 64 bits make the token a variable. */
    private static double unsignedDigits(boolean negative, String text, boolean binary, int offset) {
        int end = text.length();
        if (offset >= end) return Double.NaN;
        int position = offset;
        while (position < end && text.charAt(position) == '0') position++;
        int shift = binary ? 1 : 4;
        if (end - position > 64 / shift) return Double.NaN;
        long value = 0;
        int radix = 1 << shift;
        for (; position < end; position++) {
            int digit = Character.digit(text.charAt(position), radix);
            if (digit < 0) return Double.NaN;
            value = value << shift | digit;
        }
        return negative ? -value : value;
    }

    /** Arc Color.toDoubleBits(int, int, int, int), including its float channel round trip. */
    private static double colorBits(int red, int green, int blue, int alpha) {
        int packed = (int)(red / 255f * 255f) << 24 | (int)(green / 255f * 255f) << 16
            | (int)(blue / 255f * 255f) << 8 | (int)(alpha / 255f * 255f);
        return Double.longBitsToDouble(packed & 0xffffffffL);
    }

    /** Arc Strings.parseDouble(value, NaN): optional sign, one '.', one exponent, a trailing f/F/. ignored. */
    private static double arcDouble(String value) {
        int length = value.length();
        int sign = 1, start = 0, end = length;
        char last = value.charAt(length - 1), first = value.charAt(0);
        if (last == 'F' || last == 'f' || last == '.') end--;
        if (first == '+') start = 1;
        if (first == '-') { start = 1; sign = -1; }
        if (start >= end) return Double.NaN;
        int dot = -1, exponentAt = -1, dots = 0, exponents = 0;
        for (int i = start; i < end; i++) {
            char c = value.charAt(i);
            if (c == '.') { dot = i; dots++; }
            if (c == 'e' || c == 'E') { exponentAt = i; exponents++; }
        }
        if (dots > 1 || exponents > 1) return Double.NaN;
        if (dot != -1 && exponentAt != -1 && dot > exponentAt) return Double.NaN;
        int numberEnd = exponentAt != -1 ? exponentAt : end;
        long exponent = 0;
        if (exponentAt != -1) {
            if (exponentAt + 1 >= end) return Double.NaN;
            exponent = arcLong(value, 10, exponentAt + 1, end, Long.MIN_VALUE);
            if (exponent == Long.MIN_VALUE) return Double.NaN;
        }
        if (dot != -1 && dot < end) {
            long whole = start == dot ? 0 : arcLong(value, 10, start, dot, Long.MIN_VALUE);
            if (whole == Long.MIN_VALUE || whole < 0) return Double.NaN;
            int fractionLength = numberEnd - (dot + 1);
            if (fractionLength == 0) return whole * Math.pow(10, exponent) * sign;
            int digits = Math.min(fractionLength, 18);
            long fraction = arcLong(value, 10, dot + 1, dot + 1 + digits, Long.MIN_VALUE);
            if (fraction < 0) return Double.NaN;
            for (int i = dot + 1 + digits; i < numberEnd; i++) {
                char c = value.charAt(i);
                if (c < '0' || c > '9') return Double.NaN;
            }
            double scale = Math.pow(10, digits);
            long wholeScale = (long)scale;
            double result = whole <= (Long.MAX_VALUE - fraction) / wholeScale
                ? (whole * wholeScale + fraction) / scale : whole + fraction / scale;
            return result * Math.pow(10, exponent) * sign;
        }
        if (exponentAt != -1) {
            long whole = arcLong(value, 10, start, exponentAt, Long.MIN_VALUE);
            if (whole == Long.MIN_VALUE) return Double.NaN;
            return whole * Math.pow(10, exponent) * sign;
        }
        long whole = arcLong(value, 10, start, end, Long.MIN_VALUE);
        return whole == Long.MIN_VALUE ? Double.NaN : (double)(whole * sign);
    }

    /** Arc Strings.parseLong(text, radix, start, end, fallback). */
    private static long arcLong(String text, int radix, int start, int end, long fallback) {
        boolean negative = false;
        int i = start, length = end - start;
        long limit = -Long.MAX_VALUE;
        if (length <= 0) return fallback;
        char first = text.charAt(i);
        if (first < '0') {
            if (first == '-') { negative = true; limit = Long.MIN_VALUE; }
            else if (first != '+') return fallback;
            if (length == 1) return fallback;
            i++;
        }
        long minimum = limit / radix, result = 0;
        while (i < end) {
            int digit = Character.digit(text.charAt(i++), radix);
            if (digit < 0 || result < minimum) return fallback;
            result *= radix;
            if (result < limit + digit) return fallback;
            result -= digit;
        }
        return negative ? result : -result;
    }
}
