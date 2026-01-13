# ThreadLocal 深入分析与内存溢出风险

## 1. ThreadLocal 简介
ThreadLocal 提供了线程局部变量。这些变量不同于普通变量，因为每个访问该变量的线程（通过 `get` 或 `set` 方法）都有自己独立初始化的变量副本。ThreadLocal 实例通常是类中的 `private static` 字段，它们希望将状态与某一个线程（例如，用户 ID 或事务 ID）相关联。

## 2. 源码结构核心分析

### 2.1 核心结构
ThreadLocal 的核心在于 `Thread` 类中维护了一个 `ThreadLocalMap`。
```java
// Thread.java 源码片段
ThreadLocal.ThreadLocalMap threadLocals = null;
```

`ThreadLocal` 本身并不存储数据，它只是作为一个 **Key**，让线程从自己的 `ThreadLocalMap` 中获取对应的 **Value**。

### 2.2 ThreadLocalMap
`ThreadLocalMap` 是一个自定义的哈希表，采用 **线性探测法 (Linear Probing)** 解决哈希冲突（不同于 HashMap 的链地址法）。

它的 Entry 定义如下：
```java
static class Entry extends WeakReference<ThreadLocal<?>> {
    /** The value associated with this ThreadLocal. */
    Object value;

    Entry(ThreadLocal<?> k, Object v) {
        super(k); // Key 是弱引用
        value = v; // Value 是强引用
    }
}
```
**关键点**：`Entry` 继承自 `WeakReference`，并且 Key（即 ThreadLocal 对象）是弱引用。

## 3. 使用场景

1.  **保存线程上下文信息**：避免参数透传。
    *   **Spring 事务管理**：`TransactionSynchronizationManager` 使用 ThreadLocal 存储当前线程的 Connection。
    *   **Spring Security**：`SecurityContextHolder` 默认使用 ThreadLocal 存储当前用户的认证信息。
    *   **Web 框架**：存储当前 Request 的上下文信息。
2.  **线程安全的工具类**：避免锁竞争。
    *   **SimpleDateFormat**：它是非线程安全的，可以使用 ThreadLocal 为每个线程创建一个实例，既安全又避免了频繁创建对象的开销。

## 4. 内存溢出 (Memory Leak) 风险分析

### 4.1 为什么会有内存溢出？
内存溢出的根源在于 `ThreadLocalMap` 的生命周期跟 `Thread` 一样长，且 `Entry` 的设计存在 Key 弱引用、Value 强引用的不对称性。

**引用链关系**：
`Current Thread` -> `ThreadLocalMap` -> `Entry` -> `Value`

**过程推演**：
1.  **Key 被回收**：由于 Key (`ThreadLocal` 对象) 是弱引用。当外部没有强引用指向该 `ThreadLocal` 对象时，下一次 GC 发生时，Key 会被回收，变为 `null`。
2.  **Value 无法回收**：此时 `ThreadLocalMap` 中存在一个 `Key` 为 `null` 的 `Entry`。但是 `Value` 是强引用，只要线程 (`Thread`) 不结束，`ThreadLocalMap` 就还在，`Value` 就一直可达，GC 无法回收。
3.  **累积效应**：如果使用线程池（线程复用），线程长期存活。随着时间推移，如果不断创建临时的 ThreadLocal 并不调用 `remove()`，Map 中会有大量 Key 为 null 但 Value 占用内存的 Entry，最终导致 Memory Leak。

### 4.2 什么时候会发生？
*   **使用线程池**：线程池中的核心线程通常长期存在。
*   **未清理**：在使用完 ThreadLocal 后，没有显式调用 `remove()` 方法。
*   **大对象**：ThreadLocal 存储的对象占用内存较大。

### 4.3 为什么 Key 要设计成弱引用？
这其实是一种**补救措施**。
如果 Key 是强引用：当 ThreadLocal 对象在外部引用断开后，由于 ThreadLocalMap 中还持有强引用，ThreadLocal 对象本身也无法被回收。这样泄漏的不仅是 Value，连 Key 也泄漏了。
变成弱引用后：Key 可以被回收。JDK 在 `set`, `get`, `remove` 时，会尝试探测并清理 Key 为 null 的 Entry（`expungeStaleEntries` 方法），但这是一种**被动清理**，不及时。

## 5. 举例说明

假设一个 Web 应用：
1.  Tomcat 线程池有 200 个线程。
2.  应用处理请求时，创建了一个 `ThreadLocal` 存放了一个 10MB 的大对象。
3.  请求处理结束，没有调用 `remove()`。
4.  该线程回到线程池等待下一个请求。
5.  结果：这 10MB 内存永远无法释放。如果有 100 个这样的线程，就是 1GB 的内存泄漏。

## 6. 怎么避免？

**黄金法则**：
**每次使用完 ThreadLocal，都必须手动调用 `remove()` 方法。**

```java
ThreadLocal<String> local = new ThreadLocal<>();
try {
    local.set("有些数据");
    // 执行业务逻辑
    String data = local.get();
} finally {
    // 必须在 finally 块中清理
    local.remove();
}
```

### 总结
ThreadLocal 是把双刃剑，提供了方便的线程隔离机制，但也引入了内存管理的复杂性。理解其 WeakReference 的设计初衷和引用链关系，是安全使用的前提。
