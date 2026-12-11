package dev.seraphicness.linkbuilder.common;

import dev.seraphicness.linkbuilder.common.expr.Expression;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExpressionTest {

    private static double ev(String s, double... xyz) {
        return Expression.parse(s, "x", "y", "z").eval(xyz.length == 0 ? new double[] { 1, 2, 3 } : xyz);
    }

    @Test
    void arithmeticAndPrecedence() {
        assertEquals(7, ev("1+2*3"));
        assertEquals(512, ev("2^3^2"));
        assertEquals(14, ev("x^2+y^2+z^2"));
        assertEquals(1, ev("x<y && z>=3 || 0"));
        assertEquals(5, ev("x>y ? 4 : 5"));
        assertEquals(-3, ev("-z"));
        assertEquals(1500, ev("1.5e3"));
        assertEquals(1, ev("(0.75-sqrt(x^2+y^2))^2+z^2 < 0.25^2", 0.75, 0, 0));
        assertEquals(0, ev("(0.75-sqrt(x^2+y^2))^2+z^2 < 0.25^2", 0, 0, 0));
    }

    @Test
    void statements() {
        assertEquals(45, ev("s=0;for(i=0;i<10;i++){s+=i};s"));
        assertEquals(6, ev("s=0;for(i=1,3){s+=i}s"));
        assertEquals(3, ev("i=0;while(1){if(i>=3)break;i++};i"));
        assertEquals(9, ev("if(x>5) return 8; else return 9; 10"));
        assertEquals(2, ev("a=b=1;a+b"));
    }

    @Test
    void transformsItsInputs() {
        Expression e = Expression.parse("rotate(x,z,pi/2);y+=1", "x", "y", "z");
        double[] v = e.transform(1, 0, 0);
        assertArrayEquals(new double[] { 0, 1, 1 }, new double[] { v[0], v[1], v[2] }, 1e-9);
    }

    @Test
    void reportsErrors() {
        for (String bad : new String[] { "", "1+", "foo", "foo(1)", "1=2", "(1", "1 2", "sin(1,2)", "while(1){}", "1..2" }) {
            assertThrows(IllegalArgumentException.class, () -> ev(bad), bad);
        }
    }
}
