package net.spiralio.infinicraft.core;

/** Read-only item data visible to scripts (mirrors the Lua `item` table). */
public record ScriptItemView(String name, String kind, double attack, double nutrition, boolean throwable) {
}
