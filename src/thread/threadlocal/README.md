# ThreadLocal 深度分析

## 目录

1. [ThreadLocal 源码分析](#1-threadlocal-源码分析)
2. [核心数据结构](#2-核心数据结构)
3. [使用场景](#3-使用场景)
4. [内存泄漏原因分析](#4-内存泄漏原因分析)
5. [内存泄漏示例](#5-内存泄漏示例)
6. [如何避免内存泄漏](#6-如何避免内存泄漏)
7. [最佳实践](#7-最佳实践)

---

## 1. ThreadLocal 源码分析

### 1.1 ThreadLocal 是什么？

`ThreadLocal` 是 Java 提供的**线程本地变量**机制。它为每个使用该变量的线程都存有一份独立的副本，实现**线程间数据隔离**。

### 1.2 核心原理

```
Thread 对象
    └── ThreadLocal.ThreadLocalMap threadLocals
            └── Entry[] table
                    └── Entry (WeakReference<ThreadLocal<?>>, Object value)
```

**关键点：**
- 每个 `Thread` 对象内部持有一个 `ThreadLocalMap`
- `ThreadLocalMap` 以 `ThreadLocal` 对象为 key，用户数据为 value
- `Entry` 的 key 是**弱引用**，value 是**强引用**

---

## 2. 核心数据结构

### 2.1 ThreadLocalMap

```java
static class ThreadLocalMap {
    // Entry 继承 WeakReference
    static class Entry extends WeakReference<ThreadLocal<?>> {
        Object value;  // value 是强引用！
        
        Entry(ThreadLocal<?> k, Object v) {
            super(k);  // key 是弱引用
            value = v;
        }
    }
    
    private Entry[] table;
}
```

### 2.2 引用关系图

```
栈内存                              堆内存
┌───────────────┐
│ ThreadLocal   │ ───强引用───→ ┌─────────────────────┐
│    变量       │               │  ThreadLocal 对象    │
└───────────────┘               └─────────────────────┘
                                         ↑
                                       弱引用 (key)
                                         │
┌───────────────┐               ┌─────────────────────┐
│    Thread     │ ───强引用───→ │   ThreadLocalMap    │
│     对象      │               │  ┌───────────────┐  │
└───────────────┘               │  │    Entry      │  │
                                │  │ key (弱引用)  │  │
                                │  │ value(强引用) │──────→ 实际存储的对象
                                │  └───────────────┘  │
                                └─────────────────────┘
```

---

## 3. 使用场景

### 3.1 线程安全的日期格式化

```java
// SimpleDateFormat 非线程安全，使用 ThreadLocal 为每个线程提供独立副本
private static final ThreadLocal<SimpleDateFormat> DATE_FORMAT = 
    ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd"));
```

### 3.2 用户上下文传递

```java
// 在 Web 应用中传递用户信息
public class UserContext {
    private static final ThreadLocal<User> USER_HOLDER = new ThreadLocal<>();
    
    public static void setUser(User user) { USER_HOLDER.set(user); }
    public static User getUser() { return USER_HOLDER.get(); }
    public static void clear() { USER_HOLDER.remove(); }
}
```

### 3.3 数据库连接/事务管理

```java
// Spring 中的事务管理就使用了 ThreadLocal
private static final ThreadLocal<Connection> CONNECTION_HOLDER = new ThreadLocal<>();
```

### 3.4 分布式链路追踪

```java
// 传递 TraceId
private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();
```

---

## 4. 内存泄漏原因分析

### 4.1 为什么使用弱引用作为 Key？

**如果使用强引用：**
当 ThreadLocal 变量被置为 null 后，由于 Entry 中的 key 仍然强引用着 ThreadLocal 对象，导致无法被 GC 回收。

**使用弱引用：**
当 ThreadLocal 变量被置为 null 后，下次 GC 时 ThreadLocal 对象会被回收，Entry 的 key 变为 null。

### 4.2 内存泄漏的根本原因

虽然 key 使用弱引用，但：

1. **Entry 的 value 是强引用，不会被自动回收！**
2. **Entry 对象本身也不会被回收！**
3. **只要 Thread 存活，ThreadLocalMap 就存活，Entry 就存活，value 就存活！**

**引用链：**
```
Thread(强) → ThreadLocalMap(强) → Entry(强) → value(强) → 用户对象
```

### 4.3 特别危险的场景：线程池

| 场景 | 风险程度 | 原因 |
|------|---------|------|
| 普通线程 | 较低 | 线程结束后 ThreadLocalMap 随之销毁 |
| 线程池 | **非常高** | 核心线程长期存活，ThreadLocalMap 一直存在 |

---

## 5. 内存泄漏示例

### 5.1 错误示例1：每次创建新的 ThreadLocal

```java
ExecutorService executor = Executors.newFixedThreadPool(5);

for (int i = 0; i < 1000; i++) {
    executor.submit(() -> {
        // 错误：每次都创建新的 ThreadLocal
        ThreadLocal<byte[]> tl = new ThreadLocal<>();
        tl.set(new byte[1024 * 1024]); // 1MB
        
        // 错误：没有调用 remove()
        // 方法结束后 tl 引用消失，ThreadLocal 对象被 GC
        // 但 Entry.value (1MB数组) 仍然存在！
    });
}
// 结果：内存不断增长，最终 OOM
```

### 5.2 错误示例2：静态 ThreadLocal 不 remove

```java
private static final ThreadLocal<LargeObject> TL = new ThreadLocal<>();

executor.submit(() -> {
    TL.set(new LargeObject()); // 设置大对象
    doSomething();
    // 错误：没有 remove
    // 这个大对象会一直留在线程的 ThreadLocalMap 中
});
```

### 5.3 内存泄漏发生条件

1. ✅ 使用 ThreadLocal
2. ✅ 线程长期存活（尤其是线程池）
3. ✅ 不调用 remove()
4. ✅ 存储的对象较大或持有外部资源

---

## 6. 如何避免内存泄漏

### 6.1 核心原则：用完必须 remove

```java
try {
    threadLocal.set(value);
    // 业务逻辑
} finally {
    threadLocal.remove(); // 必须！
}
```

### 6.2 ThreadLocalMap 的自动清理机制

ThreadLocal 在 `get()`、`set()`、`remove()` 时会尝试清理 stale entry：

- `expungeStaleEntry()`: 清理指定位置的过期 Entry
- `cleanSomeSlots()`: 启发式清理部分 slot
- `expungeStaleEntries()`: 清理所有过期 Entry

**但这些清理是不确定的、延迟的，不能依赖！**

---

## 7. 最佳实践

### 7.1 声明为 private static final

```java
// ✅ 正确
private static final ThreadLocal<String> CONTEXT = new ThreadLocal<>();

// ❌ 错误：每次调用方法都创建新实例
public void method() {
    ThreadLocal<String> tl = new ThreadLocal<>();
}
```

### 7.2 使用 try-finally 确保清理

```java
try {
    CONTEXT.set(value);
    doBusinessLogic();
} finally {
    CONTEXT.remove(); // 无论是否异常都会执行
}
```

### 7.3 使用封装类统一管理

```java
public final class RequestContext {
    private static final ThreadLocal<RequestContext> HOLDER = new ThreadLocal<>();
    
    public static void init(...) { HOLDER.set(new RequestContext(...)); }
    public static RequestContext get() { return HOLDER.get(); }
    public static void clear() { HOLDER.remove(); }
}
```

### 7.4 使用 withInitial

```java
// ✅ 推荐：使用 Lambda 表达式
private static final ThreadLocal<SimpleDateFormat> SDF = 
    ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd"));
```

### 7.5 自动清理包装器

```java
// 实现 AutoCloseable，使用 try-with-resources
try (CleanableContext ctx = new CleanableContext(value)) {
    // 使用 ctx
} // 自动调用 close() → remove()
```

---

## 示例代码文件

| 文件 | 说明 |
|------|------|
| `ThreadLocalAnalysis.java` | 源码分析和原理讲解 |
| `ThreadLocalUsageExample.java` | 常见使用场景示例 |
| `ThreadLocalMemoryLeakDemo.java` | 内存泄漏演示 |
| `ThreadLocalBestPractices.java` | 最佳实践示例 |

---

## 总结

| 要点 | 说明 |
|------|------|
| **数据结构** | Thread → ThreadLocalMap → Entry(弱Key, 强Value) |
| **泄漏原因** | Value 是强引用，线程存活则 Value 不会被 GC |
| **高危场景** | 线程池 + 不 remove + 大对象 |
| **核心解决方案** | **用完必须调用 remove()** |
| **最佳实践** | static final + try-finally + remove() |
