package com.urlshortener.cli;

import java.io.BufferedReader;
import java.io.Console;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

public final class Terminal {
    private final Console console;
    private final BufferedReader input;
    private final PrintWriter output;

    public Terminal(Reader input, PrintWriter output) {
        console = null;
        this.input = new BufferedReader(input);
        this.output = output;
    }

    private Terminal(Console console) {
        this.console = console;
        input = null;
        output = console.writer();
    }

    public static Terminal system() {
        Console console = System.console();
        if (console != null) {
            return new Terminal(console);
        }
        return new Terminal(new InputStreamReader(System.in, StandardCharsets.UTF_8),
                new PrintWriter(System.out, true, StandardCharsets.UTF_8));
    }

    public PrintWriter output() {
        return output;
    }

    public String readLine(String prompt) throws IOException {
        if (console != null) {
            return console.readLine("%s", prompt);
        }
        output.print(prompt);
        output.flush();
        return input.readLine();
    }

    public String requiredLine(String prompt) throws IOException {
        String line = readLine(prompt);
        if (line == null) {
            throw new EOFException();
        }
        return line;
    }

    public char[] readPassword(String prompt) throws IOException {
        if (console == null) {
            output.println("Скрытый ввод недоступен. Введённый пароль может быть виден.");
            return requiredLine(prompt).toCharArray();
        }

        char[] password = console.readPassword("%s", prompt);
        if (password == null) {
            throw new EOFException();
        }
        return password;
    }
}
