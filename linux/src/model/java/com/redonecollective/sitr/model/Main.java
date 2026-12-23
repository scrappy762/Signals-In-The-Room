package com.redonecollective.sitr.model;

import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.Content;
import com.google.ai.edge.litertlm.Contents;
import com.google.ai.edge.litertlm.Conversation;
import com.google.ai.edge.litertlm.ConversationConfig;
import com.google.ai.edge.litertlm.Engine;
import com.google.ai.edge.litertlm.EngineConfig;
import com.google.ai.edge.litertlm.Message;
import com.google.ai.edge.litertlm.SamplerConfig;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Runs the language model in its own process, so a crash or a shortage of memory in it cannot take a survey down.
 * It reads the instructions and the question on standard input and answers on standard output, each as a length and
 * UTF-8 text. It opens no network connection. It is Java because the library is built with a newer Kotlin than SITR.
 */
public final class Main {
    /** Room for the findings, both tries' notes and the answer. */
    private static final int TOKENS = 4096;

    public static void main(String[] args) throws IOException {
        // The library prints to standard output, so answers get their own handle on it.
        DataOutputStream out = new DataOutputStream(new FileOutputStream(FileDescriptor.out));
        System.setOut(System.err);
        DataInputStream in = new DataInputStream(System.in);
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
        if (args.length > 2) threads = Integer.parseInt(args[2]);
        try (Engine engine = new Engine(new EngineConfig(args[0], new Backend.CPU(threads, null), null, null, TOKENS, null, args[1]))) {
            engine.initialize();
            write(out, "ready");
            while (true) {
                String system;
                try {
                    system = read(in);
                } catch (EOFException e) {
                    return;
                }
                String question = read(in);
                // Always the likeliest word, so the same findings give the same draft.
                ConversationConfig how = new ConversationConfig(Contents.Companion.of(system), List.of(), List.of(), new SamplerConfig(1, 1.0, 1.0, 0));
                try (Conversation talk = engine.createConversation(how)) {
                    write(out, text(talk.sendMessage(question)));
                }
            }
        }
    }

    private static String text(Message m) {
        StringBuilder s = new StringBuilder();
        for (Content c : m.getContents().getContents()) if (c instanceof Content.Text t) s.append(t.getText());
        return s.toString();
    }

    private static String read(DataInputStream in) throws IOException {
        return new String(in.readNBytes(in.readInt()), StandardCharsets.UTF_8);
    }

    private static void write(DataOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
        out.flush();
    }
}
