# ThreadLocal 深度解析

## 1. ThreadLocal 源码分析

ThreadLocal 提供线程局部变量。这些变量不同于普通变量，因为每个访问该变量的线程都有自己独立的、初始化的变量副本。

### 核心结构

ThreadLocal 的核心实现并不在 `ThreadLocal` 类本身存储数据，而是利用了 `Thread` 类。

在 `Thread` 类的源码中，有一个成员变量：

```java
/* ThreadLocal values pertaining to this thread. This map is maintained
 * by the ThreadLocal class. */
ThreadLocal.ThreadLocalMap threadLocals = null;
```

每个 `Thread` 对象维护一个 `ThreadLocalMap`。这个 Map 的 Key 是 `ThreadLocal` 实例本身，Value 是真正要存储的对象。

### ThreadLocalMap 与 Entry

`ThreadLocalMap` 是 `ThreadLocal` 的静态内部类，它是一个定制的 Hash Map。

```java
static class ThreadLocalMap {
    static class Entry extends WeakReference<ThreadLocal<?>> {
        /** The value associated with this ThreadLocal. */
        Object value;

        Entry(ThreadLocal<?> k, Object v) {
            super(k);
            value = v;
        }
    }
    // ...
}
```

**关键点：** `Entry` 继承自 `WeakReference`，并且将 `ThreadLocal` 对象作为弱引用 Key。这意味着，如果 `ThreadLocal` 对象没有其他强引用指向它，它可能会在 GC 时被回收，此时 Entry 的 Key 变为 `null`。

### set() 方法逻辑

```java
public void set(T value) {
    Thread t = Thread.currentThread();
    ThreadLocalMap map = getMap(t);
    if (map != null)
        map.set(this, value);
    else
        createMap(t, value);
}
```

调用 `set` 时，先获取当前线程的 `ThreadLocalMap`，如果存在则设置值，不存在则创建。

---

## 2. 使用场景

1.  **保存线程上下文信息**：避免在方法调用链中传递参数。例如：
    *   Spring Security / Shiro 保存当前登录用户信息。
    *   Web 框架保存 Request/Response 对象。
    *   日志框架（如 MDC）保存 traceId。
2.  **线程安全的工具类对象**：避免每次使用都创建新对象，或者避免加锁。例如：
    *   `SimpleDateFormat`（非线程安全，可用 ThreadLocal 包装实现线程隔离）。
    *   数据库连接 Connection（Hibernate Session, MyBatis SqlSession）。

---

## 3. 内存溢出（Memory Leak）风险分析

### 为什么会有内存溢出风险？

引用链如下：
`Current Thread` (强引用) -> `ThreadLocalMap` (强引用) -> `Entry` -> `Value` (强引用)

虽然 `Entry` 的 Key (`ThreadLocal`) 是**弱引用**，但 Value 是**强引用**。

**溢出过程：**

1.  假设我们在一个方法中定义了一个 `ThreadLocal` 变量。
2.  当方法执行完毕，栈帧销毁，指向 `ThreadLocal` 对象的强引用消失。
3.  因为 Entry 的 Key 是弱引用，下一次 GC 时，这个 `ThreadLocal` 对象会被回收，Key 变为 `null`。
4.  此时，`ThreadLocalMap` 中就出现了一个 Key 为 `null` 的 Entry。
5.  但是，这个 Entry 的 Value 对象依然被 `Thread` -> `ThreadLocalMap` -> `Entry` 强引用着。
6.  如果当前线程是**线程池中的线程**（生命周期很长，不会销毁），那么这个 Value 对象就会一直驻留在内存中，无法被 GC 回收，导致内存泄漏。
7.  虽然 `ThreadLocalMap` 的 `get`, `set`, `remove` 方法在调用时会尝试探测并清理 Key 为 `null` 的 Entry（expungeStaleEntry），但如果用户不再调用这些方法，或者长时间不调用，泄漏就会持续存在。

### 内存溢出场景举例

**场景：线程池中使用 ThreadLocal 且未清理**

```java
// 伪代码演示
ExecutorService pool = Executors.newFixedThreadPool(100);
for (int i = 0; i < 10000; i++) {
    pool.execute(() -> {
        ThreadLocal<BigObject> tl = new ThreadLocal<>();
        tl.set(new BigObject()); // 5MB 对象
        // 业务逻辑...
        // 忘记调用 tl.remove();
    });
}
```

在这个例子中：
1.  线程池核心线程长期存活。
2.  每次任务都创建一个新的 `ThreadLocal` 并 set 大对象。
3.  任务结束，`tl` 局部变量失效，`ThreadLocal` 实例被回收（Key=null）。
4.  但是 `BigObject` 依然存在于线程的 `ThreadLocalMap` 中。
5.  随着任务不断执行，线程的 Map 中积累了大量 Key=null, Value=BigObject 的 Entry，最终导致 OutOfMemoryError。

---

## 4. 如何避免内存溢出

**核心原则：谁使用，谁清理。**

必须在使用的最后，显式调用 `remove()` 方法。

### 最佳实践

使用 `try-finally` 块确保清理执行：

```java
ThreadLocal<User> userContext = new ThreadLocal<>();

try {
    userContext.set(currentUser);
    // 执行业务逻辑
    doSomething();
} finally {
    // 务必清理，防止内存泄漏，也防止线程复用导致的数据混乱
    userContext.remove();
}
```

### 总结

1.  **弱引用 Key 只是辅助**：ThreadLocal 使用 WeakReference 作为 Key 可以在一定程度上解决 Key 的泄漏，但无法解决 Value 的泄漏。
2.  **线程池是放大器**：在线程频繁销毁的场景下（如直接 new Thread），ThreadLocal 泄漏影响不大（随线程销毁而回收）。但在线程池场景下，危害极大。
3.  **显式 remove**：这是唯一最安全、最正确的做法。
