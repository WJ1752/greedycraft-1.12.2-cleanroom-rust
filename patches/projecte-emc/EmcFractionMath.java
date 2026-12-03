package moze_intel.projecte.emc.arithmetics;

import java.math.BigInteger;
import moze_intel.projecte.shaded.org.apache.commons.math3.fraction.BigFraction;

/** Exact shortcuts for integer EMC in ProjectE 1.4.1's fraction mapper. */
public final class EmcFractionMath {
    private EmcFractionMath() {}

    public static BigInteger gcd(BigInteger numerator, BigInteger denominator) {
        return BigInteger.ONE.equals(denominator) ? BigInteger.ONE : numerator.gcd(denominator);
    }

    public static BigFraction multiply(BigFraction value, long factor) {
        return factor == 1 && isPlainInteger(value) ? canonicalZero(value) : value.multiply(factor);
    }

    public static BigFraction divide(BigFraction value, long divisor) {
        return divisor == 1 && isPlainInteger(value) ? canonicalZero(value) : value.divide(divisor);
    }

    public static BigFraction hiddenValue(BigFraction value) {
        // FullBigFractionArithmetic has already applied its free sentinel and overflow rules.
        // A negative numerator can still exceed the range of long; retain upstream narrowing.
        if (isPlainInteger(value) && value.getNumerator().bitLength() <= 63) return value;
        if (BigFraction.ZERO.compareTo(value) <= 0 && value.compareTo(BigFraction.ONE) < 0) return value;
        return new BigFraction(value.longValue());
    }

    private static boolean isPlainInteger(BigFraction value) {
        return value.getClass() == BigFraction.class && BigInteger.ONE.equals(value.getDenominator());
    }

    private static BigFraction canonicalZero(BigFraction value) {
        return value.getNumerator().signum() == 0 ? BigFraction.ZERO : value;
    }
}
