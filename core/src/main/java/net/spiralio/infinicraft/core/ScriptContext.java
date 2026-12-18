package net.spiralio.infinicraft.core;

import java.util.List;
import java.util.Objects;

/**
 * Capability surface exposed to definition scripts. Implementations live in
 * common (gameplay effects) or test fakes (recording). No Lua types leak here.
 */
public interface ScriptContext {
    void heal(double amount);

    void harm(double amount);

    void feed(double amount);

    void launch(double power);

    void light(double level, double seconds);

    void consume();

    void say(String text);

    void spawnItem(String name, int count);

    void setBlock(boolean above, String name);

    /** Recording wrapper: appends "method(args)" strings to calls for every invocation. */
    static ScriptContext recording(ScriptContext delegate, List<String> calls) {
        Objects.requireNonNull(delegate, "delegate");
        Objects.requireNonNull(calls, "calls");
        return new ScriptContext() {
            @Override public void heal(double amount) { calls.add("heal(" + amount + ")"); delegate.heal(amount); }
            @Override public void harm(double amount) { calls.add("harm(" + amount + ")"); delegate.harm(amount); }
            @Override public void feed(double amount) { calls.add("feed(" + amount + ")"); delegate.feed(amount); }
            @Override public void launch(double power) { calls.add("launch(" + power + ")"); delegate.launch(power); }
            @Override public void light(double level, double seconds) { calls.add("light(" + level + "," + seconds + ")"); delegate.light(level, seconds); }
            @Override public void consume() { calls.add("consume()"); delegate.consume(); }
            @Override public void say(String text) { calls.add("say(" + text + ")"); delegate.say(text); }
            @Override public void spawnItem(String name, int count) { calls.add("spawnItem(" + name + "," + count + ")"); delegate.spawnItem(name, count); }
            @Override public void setBlock(boolean above, String name) { calls.add("setBlock(" + above + "," + name + ")"); delegate.setBlock(above, name); }
        };
    }

    /** No-op context for smoke tests that only record calls. */
    static ScriptContext noop(List<String> calls) {
        return recording(new ScriptContext() {
            @Override public void heal(double amount) { }
            @Override public void harm(double amount) { }
            @Override public void feed(double amount) { }
            @Override public void launch(double power) { }
            @Override public void light(double level, double seconds) { }
            @Override public void consume() { }
            @Override public void say(String text) { }
            @Override public void spawnItem(String name, int count) { }
            @Override public void setBlock(boolean above, String name) { }
        }, calls);
    }
}
