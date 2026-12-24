package io.github.szino.timeledger;

import static org.assertj.core.api.Assertions.assertThat;

import module java.base;

import org.junit.jupiter.api.Test;

/**
 * Proof that the build's tools understand Java 25: javac with -Werror, Error Prone and
 * google-java-format all read this file. It uses syntax that is final only since Java 25 (module
 * imports, JEP 511; statements before super(), JEP 513) and since Java 22 (unnamed variables, JEP
 * 456). If a tool upgrade loses Java 25 support, the build fails here.
 */
class Jdk25SyntaxTest {

  /** JEP 513: a check before the call to super(). */
  static final class Positive extends Number {
    private static final long serialVersionUID = 1L;
    private final int value;

    Positive(int value) {
      if (value <= 0) {
        throw new IllegalArgumentException("not positive: " + value);
      }
      super();
      this.value = value;
    }

    @Override
    public int intValue() {
      return value;
    }

    @Override
    public long longValue() {
      return value;
    }

    @Override
    public float floatValue() {
      return value;
    }

    @Override
    public double doubleValue() {
      return value;
    }
  }

  sealed interface Shape permits Square, Circle {}

  record Square(int side) implements Shape {}

  record Circle(int radius) implements Shape {}

  @Test
  void compilesAndRunsJava25Syntax() {
    // JEP 511: List comes from "import module java.base".
    List<Shape> shapes = List.of(new Square(2), new Circle(1));
    int squares = 0;
    for (Shape shape : shapes) {
      // JEP 456: unnamed pattern variable.
      squares +=
          switch (shape) {
            case Square _ -> 1;
            case Circle _ -> 0;
          };
    }
    assertThat(squares).isEqualTo(1);
    assertThat(new Positive(3).intValue()).isEqualTo(3);
  }
}
