# ThreadLocal 深入分析

## 1. ThreadLocal 源码分析

`ThreadLocal` 提供线程局部变量。这些变量不同于普通变量，因为每个访问该变量的线程（通过 `get` 或 `set` 方法）都有自己独立初始化的变量副本。

### 核心结构：ThreadLocalMap

ThreadLocal 的核心在于 `ThreadLocalMap`。每个 `Thread` 对象中都有一个 `ThreadLocal.ThreadLocalMap` 类型的成员变量 `threadLocals`。

```java
// Thread.java 源码片段
ThreadLocal.ThreadLocalMap threadLocals = null;
```

`ThreadLocalMap` 是一个自定义的哈希表，用于存储线程的局部变量。它的 Entry 定义如下：

```java
// ThreadLocal.java 内部类 ThreadLocalMap 的 Entry
static class Entry extends WeakReference<ThreadLocal<?>> {
    /** The value associated with this ThreadLocal. */
    Object value;

    Entry(ThreadLocal<?> k, Object v) {
        super(k);
        value = v;
    }
}
```

**关键点**：
*   `Entry` 继承自 `WeakReference`。
*   Key 是 `ThreadLocal` 对象本身（弱引用）。
*   Value 是线程变量的具体值（强引用）。

### get() 方法流程

1.  获取当前线程 `Thread.currentThread()`。
2.  获取当前线程的 `threadLocals` map。
3.  如果 map 不为空，以当前 `ThreadLocal` 实例为 key 获取 Entry。
4.  如果 Entry 存在，返回 value。
5.  如果 map 为空或 Entry 不存在，调用 `setInitialValue()` 进行初始化。

### set() 方法流程

1.  获取当前线程。
2.  获取当前线程的 `threadLocals` map。
3.  如果 map 存在，直接 `map.set(this, value)`。
4.  如果 map 不存在，调用 `createMap(t, value)` 创建 map 并赋值。

## 2. 使用场景

`ThreadLocal` 适用于每个线程需要自己独立的实例且该实例需要在方法间共享的场景。

1.  **存储用户上下文信息**：如 Spring Security 获取当前用户 ID、用户信息。
2.  **数据库连接/Session管理**：如 Hibernate 的 Session 管理，确保一个线程处理事务时使用同一个数据库连接。
3.  **SimpleDateFormat**：解决 SimpleDateFormat 非线程安全的问题（虽然现在推荐用 DateTimeFormatter）。
4.  **跨层传递参数**：避免在方法参数中层层传递某些上下文信息（如 TraceId）。

## 3. 内存溢出（Memory Leak）风险分析

### 为什么会有内存溢出风险？

`ThreadLocalMap` 的 `Entry` 中的 Key 是 `ThreadLocal` 的弱引用，而 Value 是强引用。

`ThreadLocal` 引用关系图：
`Thread` -> `ThreadLocalMap` -> `Entry` -> `Key (WeakReference<ThreadLocal>)` & `Value (StrongReference)`

*   **Key 的回收**：当外部没有强引用指向 `ThreadLocal` 对象时，在下一次 GC 时，Key 会被回收，Entry 中的 Key 变为 `null`。
*   **Value 的残留**：如果线程一直在运行（例如在**线程池**中），且没有显式调用 `remove()`，那么这个 `Entry` (Key=null, Value=Object) 就会一直存在于 `ThreadLocalMap` 中。
*   **后果**：虽然 Key 为 null 了，但 Value 依然被 `Thread` -> `ThreadLocalMap` -> `Entry` 引用着，无法被 GC 回收，导致内存泄漏。

### 内存溢出举例

**场景**：Web 应用中使用线程池处理请求。

1.  应用定义了一个 `static final ThreadLocal<BigObject> local = new ThreadLocal<>();`
2.  线程池中的线程 T1 处理请求 A，调用 `local.set(new BigObject())` (分配了 50MB 内存)。
3.  请求 A 处理结束，但没有调用 `local.remove()`。
4.  线程 T1 回到线程池，等待下一个任务。此时 T1 的 `threadLocals` Map 中仍然持有对那个 50MB `BigObject` 的引用。
5.  如果 `local` 引用本身丢失（虽若是 static final 通常不会丢失，但假设是动态创建的 ThreadLocal），Key 可能会被回收变成 null，但 Value (50MB) 依然无法回收。
6.  随着请求增多，线程池中所有线程都持有了未释放的大对象，最终导致 Heap 内存溢出 (OOM)。

### 怎么避免？

**黄金法则**：使用完 `ThreadLocal` 后，**务必**在 `finally` 代码块中调用 `remove()` 方法。

```java
ThreadLocal<String> local = new ThreadLocal<>();
try {
    local.set("有些数据");
    // 执行业务逻辑
} finally {
    local.remove(); // 防止内存泄漏
}
```

`ThreadLocalMap` 内部也有一些“探测式清理”机制（expungeStaleEntry），在 `set()` 和 `get()` 时会尝试清理 Key 为 null 的 Entry，但这是被动的，不能完全依赖它来防止泄漏，特别是在线程池场景下。
