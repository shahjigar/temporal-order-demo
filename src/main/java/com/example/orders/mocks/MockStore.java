package com.example.orders.mocks;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Supplier;

/**
 * Persists mock "external system" state so it survives an app restart. The external systems would not forget a
 * charge just because our worker crashed, and the worker-crash demo depends on that.
 */
public class MockStore {

    private final Path dir;

    private MockStore(Path dir) {
        this.dir = dir;
    }

    public static MockStore inMemory() {
        return new MockStore(null);
    }

    public static MockStore fileBacked(Path dir) {
        return new MockStore(dir);
    }

    @SuppressWarnings("unchecked")
    public synchronized <T extends Serializable> T load(String name, Supplier<T> fresh) {
        if (dir == null || !Files.exists(dir.resolve(name))) {
            return fresh.get();
        }
        try (var in = new ObjectInputStream(Files.newInputStream(dir.resolve(name)))) {
            return (T) in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            return fresh.get();
        }
    }

    public synchronized void save(String name, Serializable value) {
        if (dir == null) {
            return;
        }
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(name + ".tmp");
            try (var out = new ObjectOutputStream(Files.newOutputStream(tmp))) {
                out.writeObject(value);
            }
            Files.move(tmp, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
