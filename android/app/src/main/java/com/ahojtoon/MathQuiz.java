package com.ahojtoon;

import java.util.Random;

/** One + or − question whose operands and result all sit in 0..20. */
final class MathQuiz {
    final int left;
    final int right;
    final boolean plus;
    final int answer;

    private MathQuiz(int left, int right, boolean plus, int answer) {
        this.left = left;
        this.right = right;
        this.plus = plus;
        this.answer = answer;
    }

    static MathQuiz make(Random random) {
        if (random.nextBoolean()) {
            int a = random.nextInt(21);
            int b = random.nextInt(21 - a);
            return new MathQuiz(a, b, true, a + b);
        }
        int a = random.nextInt(21);
        int b = random.nextInt(a + 1);
        return new MathQuiz(a, b, false, a - b);
    }

    String prompt() {
        return left + (plus ? " + " : " - ") + right + " = ?";
    }
}
