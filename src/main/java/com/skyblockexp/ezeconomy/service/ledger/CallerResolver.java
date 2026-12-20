package com.skyblockexp.ezeconomy.service.ledger;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Works out which plugin triggered a Vault call by walking the call stack to the first class that
 * belongs to a plugin other than EzEconomy (and other than Vault itself). Vault passes no reason or
 * caller, so this is a heuristic: a call that hops through another plugin's wrapper economy is
 * attributed to that wrapper, and a call with no plugin on the stack yields {@code null}.
 */
public final class CallerResolver {
    private static final Object NONE = new Object();

    private final Function<Class<?>, String> pluginNameOf;
    private final Set<String> ignored;
    private final Map<Class<?>, Object> cache = new ConcurrentHashMap<>();

    /**
     * @param pluginNameOf name of the plugin that provides a class, or {@code null} when it is not
     *                     from a plugin (server, JDK)
     * @param ignored      plugin names to skip, such as EzEconomy and Vault
     */
    public CallerResolver(Function<Class<?>, String> pluginNameOf, Set<String> ignored) {
        this.pluginNameOf = pluginNameOf;
        this.ignored = ignored;
    }

    /** Returns the name of the first foreign plugin on the current call stack, or {@code null}. */
    public String resolve() {
        return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames ->
                resolve(frames.map(StackWalker.StackFrame::getDeclaringClass).iterator()));
    }

    /** Same as {@link #resolve()} for an explicit list of classes, innermost call first. */
    public String resolve(java.util.Iterator<Class<?>> classes) {
        while (classes.hasNext()) {
            Object name = cache.computeIfAbsent(classes.next(), c -> {
                String n = pluginNameOf.apply(c);
                return n == null || ignored.contains(n) ? NONE : n;
            });
            if (name != NONE) return (String) name;
        }
        return null;
    }
}
