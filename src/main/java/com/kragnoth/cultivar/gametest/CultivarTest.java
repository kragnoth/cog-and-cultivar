package com.kragnoth.cultivar.gametest;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code static void test(GameTestHelper)} method in a class listed in {@link GameTests}. After adding, renaming
 * or removing one, run {@code python3 tools/data/gen_game_tests.py}: 26.1 reads tests from datapack entries.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface CultivarTest {
    int ticks() default 100;

    /** Tests of different environments never run at the same time. All of them run at noon. */
    String environment() default "noon";
}
