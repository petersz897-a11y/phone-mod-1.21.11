package dev.craftphone;

import dev.craftphone.apps.Calc;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CalcTest {
    @Test void precedenceAndParentheses() {
        assertEquals(14, Calc.eval("2+3*4"));
        assertEquals(20, Calc.eval("(2+3)*4"));
        assertEquals(512, Calc.eval("2^3^2"));
        assertEquals(-5, Calc.eval("-(2+3)"));
        assertEquals(1, Calc.eval("7%3"));
        assertEquals(2.5, Calc.eval("5\u00F72"));
        assertEquals(6, Calc.eval("2\u00D73"));
    }

    @Test void errorsAreReported() {
        assertThrows(ArithmeticException.class, () -> Calc.eval("1/0"));
        assertThrows(IllegalArgumentException.class, () -> Calc.eval("(1+2"));
        assertThrows(IllegalArgumentException.class, () -> Calc.eval("1+"));
        assertThrows(IllegalArgumentException.class, () -> Calc.eval("abc"));
        assertThrows(IllegalArgumentException.class, () -> Calc.eval(""));
    }

    @Test void formatting() {
        assertEquals("3", Calc.format(3.0));
        assertEquals("0.3333333333", Calc.format(1 / 3.0));
        assertEquals("2.5", Calc.format(2.5));
    }
}
