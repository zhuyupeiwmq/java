# ThreadLocal 深度源码分析

## 目录
1. [ThreadLocal 概述](#1-threadlocal-概述)
2. [核心数据结构](#2-核心数据结构)
3. [源码深度分析](#3-源码深度分析)
4. [内存泄漏风险分析](#4-内存泄漏风险分析)
5. [使用场景](#5-使用场景)
6. [最佳实践](#6-最佳实践)

---

## 1. ThreadLocal 概述

ThreadLocal 是 Java 提供的一种**线程本地变量**机制，它可以让每个线程都拥有自己独立的变量副本，从而实现线程隔离，避免多线程环境下的数据共享问题。

### 核心特点
- **线程隔离**：每个线程都有自己独立的变量副本
- **无锁设计**：不需要同步机制，性能较高
- **避免参数传递**：可以在同一线程内的不同方法间隐式传递数据

---

## 2. 核心数据结构

### 2.1 整体架构

```
Thread
  └── ThreadLocal.ThreadLocalMap threadLocals
        └── Entry[] table
              └── Entry extends WeakReference<ThreadLocal<?>>
                    ├── referent (弱引用指向 ThreadLocal 对象)
                    └── Object value (强引用指向实际存储的值)
```

### 2.2 关键类关系

```java
public class Thread {
    // 每个线程都有一个 ThreadLocalMap
    ThreadLocal.ThreadLocalMap threadLocals = null;
    
    // 用于 InheritableThreadLocal
    ThreadLocal.ThreadLocalMap inheritableThreadLocals = null;
}

public class ThreadLocal<T> {
    // 内部类 ThreadLocalMap
    static class ThreadLocalMap {
        // Entry 继承 WeakReference
        static class Entry extends WeakReference<ThreadLocal<?>> {
            Object value; // 强引用
            
            Entry(ThreadLocal<?> k, Object v) {
                super(k);  // ThreadLocal 是弱引用
                value = v; // value 是强引用
            }
        }
        
        private Entry[] table; // 存储数据的数组
    }
}
```

### 2.3 引用关系图

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                              Thread 对象                                     │
│  ┌───────────────────────────────────────────────────────────────────────┐ │
│  │                    ThreadLocalMap threadLocals                         │ │
│  │  ┌─────────────────────────────────────────────────────────────────┐  │ │
│  │  │                     Entry[] table                                │  │ │
│  │  │                                                                  │  │ │
│  │  │   Entry[0]    Entry[1]    Entry[2]    ...    Entry[n-1]         │  │ │
│  │  │      │            │           │                   │              │  │ │
│  │  │      ▼            ▼           ▼                   ▼              │  │ │
│  │  │   ┌─────┐     ┌─────┐     ┌─────┐             ┌─────┐           │  │ │
│  │  │   │Entry│     │Entry│     │Entry│             │Entry│           │  │ │
│  │  │   │     │     │     │     │     │             │     │           │  │ │
│  │  │   │ key │ ──▸ │ key │ ──▸ │ key │ ──▸   ...   │ key │ ──▸       │  │ │
│  │  │   │(弱) │     │(弱) │     │(弱) │             │(弱) │           │  │ │
│  │  │   │     │     │     │     │     │             │     │           │  │ │
│  │  │   │value│     │value│     │value│             │value│           │  │ │
│  │  │   │(强) │     │(强) │     │(强) │             │(强) │           │  │ │
│  │  │   └──┬──┘     └──┬──┘     └──┬──┘             └──┬──┘           │  │ │
│  │  │      │            │           │                   │              │  │ │
│  │  └──────┼────────────┼───────────┼───────────────────┼──────────────┘  │ │
│  └─────────┼────────────┼───────────┼───────────────────┼─────────────────┘ │
└────────────┼────────────┼───────────┼───────────────────┼───────────────────┘
             │            │           │                   │
     弱引用  ▼    弱引用  ▼   弱引用  ▼           弱引用  ▼
        ┌────────┐  ┌────────┐  ┌────────┐         ┌────────┐
        │Thread- │  │Thread- │  │Thread- │         │Thread- │
        │Local1  │  │Local2  │  │Local3  │   ...   │LocalN  │
        └───┬────┘  └───┬────┘  └───┬────┘         └───┬────┘
            │            │           │                   │
    强引用  ▼    强引用  ▼   强引用  ▼           强引用  ▼
        ┌────────┐  ┌────────┐  ┌────────┐         ┌────────┐
        │ Value1 │  │ Value2 │  │ Value3 │   ...   │ ValueN │
        └────────┘  └────────┘  └────────┘         └────────┘
```

---

## 3. 源码深度分析

### 3.1 ThreadLocal.set() 方法

```java
public void set(T value) {
    // 1. 获取当前线程
    Thread t = Thread.currentThread();
    // 2. 获取当前线程的 ThreadLocalMap
    ThreadLocalMap map = getMap(t);
    // 3. 如果 map 存在，直接设置值
    if (map != null) {
        map.set(this, value);  // key 是当前 ThreadLocal 对象
    } else {
        // 4. 如果 map 不存在，创建并初始化
        createMap(t, value);
    }
}

// 获取线程的 ThreadLocalMap
ThreadLocalMap getMap(Thread t) {
    return t.threadLocals;
}

// 创建 ThreadLocalMap
void createMap(Thread t, T firstValue) {
    t.threadLocals = new ThreadLocalMap(this, firstValue);
}
```

### 3.2 ThreadLocalMap.set() 方法（核心）

```java
private void set(ThreadLocal<?> key, Object value) {
    Entry[] tab = table;
    int len = tab.length;
    // 1. 计算哈希槽位置
    int i = key.threadLocalHashCode & (len - 1);

    // 2. 线性探测法处理哈希冲突
    for (Entry e = tab[i]; e != null; e = tab[i = nextIndex(i, len)]) {
        ThreadLocal<?> k = e.get();

        // 2.1 找到相同的 key，更新 value
        if (k == key) {
            e.value = value;
            return;
        }

        // 2.2 发现 stale entry（key 已被 GC 回收）
        if (k == null) {
            // 替换过期的 entry，并清理其他过期 entry
            replaceStaleEntry(key, value, i);
            return;
        }
    }

    // 3. 找到空位置，创建新的 Entry
    tab[i] = new Entry(key, value);
    int sz = ++size;
    
    // 4. 清理过期 entry，判断是否需要扩容
    if (!cleanSomeSlots(i, sz) && sz >= threshold) {
        rehash();
    }
}
```

### 3.3 ThreadLocal.get() 方法

```java
public T get() {
    Thread t = Thread.currentThread();
    ThreadLocalMap map = getMap(t);
    if (map != null) {
        // 根据当前 ThreadLocal 对象获取 Entry
        ThreadLocalMap.Entry e = map.getEntry(this);
        if (e != null) {
            @SuppressWarnings("unchecked")
            T result = (T) e.value;
            return result;
        }
    }
    // map 为空或者没找到对应的 Entry，返回初始值
    return setInitialValue();
}

// 设置初始值
private T setInitialValue() {
    // 调用 initialValue() 方法获取初始值（可被子类重写）
    T value = initialValue();
    Thread t = Thread.currentThread();
    ThreadLocalMap map = getMap(t);
    if (map != null) {
        map.set(this, value);
    } else {
        createMap(t, value);
    }
    return value;
}

// 默认初始值为 null
protected T initialValue() {
    return null;
}
```

### 3.4 ThreadLocal.remove() 方法

```java
public void remove() {
    ThreadLocalMap m = getMap(Thread.currentThread());
    if (m != null) {
        m.remove(this);
    }
}

// ThreadLocalMap.remove()
private void remove(ThreadLocal<?> key) {
    Entry[] tab = table;
    int len = tab.length;
    int i = key.threadLocalHashCode & (len - 1);
    for (Entry e = tab[i]; e != null; e = tab[i = nextIndex(i, len)]) {
        if (e.get() == key) {
            // 清除弱引用
            e.clear();
            // 清理该槽位
            expungeStaleEntry(i);
            return;
        }
    }
}
```

### 3.5 哈希值计算（黄金分割数）

```java
public class ThreadLocal<T> {
    // 每个 ThreadLocal 对象都有唯一的 hashCode
    private final int threadLocalHashCode = nextHashCode();
    
    // 原子计数器
    private static AtomicInteger nextHashCode = new AtomicInteger();
    
    // 黄金分割数（0x61c88647）
    // 这个魔数可以让哈希值分布更均匀，减少冲突
    private static final int HASH_INCREMENT = 0x61c88647;
    
    private static int nextHashCode() {
        return nextHashCode.getAndAdd(HASH_INCREMENT);
    }
}
```

---

## 4. 内存泄漏风险分析

### 4.1 为什么会有内存泄漏风险？

**核心问题：Entry 中 key 是弱引用，value 是强引用**

```java
static class Entry extends WeakReference<ThreadLocal<?>> {
    Object value;  // 强引用！
    
    Entry(ThreadLocal<?> k, Object v) {
        super(k);   // key 是弱引用
        value = v;  // value 是强引用
    }
}
```

**内存泄漏场景分析：**

```
场景：ThreadLocal 对象被 GC 回收，但 Value 无法被回收

时间线：
┌──────────────────────────────────────────────────────────────────────────┐
│ T1: 正常状态                                                              │
│                                                                          │
│   ThreadLocal ref ─────(强引用)─────▶ ThreadLocal 对象                    │
│                                              ▲                           │
│                                              │                           │
│   Thread ──▶ ThreadLocalMap ──▶ Entry[] ──▶ Entry                        │
│                                              │     (弱引用)               │
│                                              └───▶ key ────────────┘     │
│                                              └───▶ value ──(强引用)──▶ V │
├──────────────────────────────────────────────────────────────────────────┤
│ T2: ThreadLocal ref = null; 用户主动解除强引用                            │
│                                                                          │
│   ThreadLocal ref ──X──(强引用被断开)                                     │
│                                                                          │
│   Thread ──▶ ThreadLocalMap ──▶ Entry[] ──▶ Entry                        │
│                                              │     (弱引用)               │
│                                              └───▶ key ──▶ ThreadLocal   │
│                                              └───▶ value ──(强引用)──▶ V │
├──────────────────────────────────────────────────────────────────────────┤
│ T3: GC 发生，ThreadLocal 被回收（因为只有弱引用指向它）                     │
│                                                                          │
│   Thread ──▶ ThreadLocalMap ──▶ Entry[] ──▶ Entry                        │
│                                              │                           │
│                                              └───▶ key = null (已被GC)    │
│                                              └───▶ value ──(强引用)──▶ V │
│                                                                          │
│   ⚠️ 此时 Entry 成为 "stale entry"：                                      │
│      - key 已经被 GC 回收，变成 null                                       │
│      - value 还是强引用，无法被回收！                                       │
│      - 如果线程不结束，value 永远无法被回收 = 内存泄漏！                     │
└──────────────────────────────────────────────────────────────────────────┘
```

### 4.2 线程池场景下的内存泄漏（最危险！）

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                            线程池 (核心线程不会销毁)                          │
│                                                                             │
│   ┌─────────────────────────────────────────────────────────────────────┐   │
│   │  Thread-1 (核心线程，永不销毁)                                        │   │
│   │                                                                     │   │
│   │  threadLocals ──▶ ThreadLocalMap                                    │   │
│   │                          │                                          │   │
│   │                          ▼                                          │   │
│   │                    Entry[0]: key=null, value=大对象1 (10MB) ❌泄漏   │   │
│   │                    Entry[1]: key=null, value=大对象2 (10MB) ❌泄漏   │   │
│   │                    Entry[2]: key=null, value=大对象3 (10MB) ❌泄漏   │   │
│   │                    ...                                              │   │
│   │                    Entry[n]: key=null, value=大对象n ❌泄漏          │   │
│   │                                                                     │   │
│   │  ⚠️ 线程不销毁 = ThreadLocalMap 不销毁 = Entry 不销毁 = Value 不回收  │   │
│   └─────────────────────────────────────────────────────────────────────┘   │
│                                                                             │
│   ... Thread-2, Thread-3, ... 同样的问题                                    │
│                                                                             │
└─────────────────────────────────────────────────────────────────────────────┘

随着任务不断执行，内存不断累积，最终 OOM！
```

### 4.3 内存泄漏的条件

必须同时满足以下条件才会发生内存泄漏：

1. **使用线程池**：线程被复用，不会销毁
2. **ThreadLocal 引用被置为 null**：导致 Entry 的 key 变成 null
3. **没有调用 remove()**：没有主动清理 Entry
4. **没有触发清理机制**：后续没有 set/get 操作来触发 expungeStaleEntry

---

## 5. 使用场景

### 5.1 数据库连接管理

```java
public class ConnectionManager {
    private static ThreadLocal<Connection> connectionHolder = 
        ThreadLocal.withInitial(() -> {
            try {
                return DriverManager.getConnection(DB_URL);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
    
    public static Connection getConnection() {
        return connectionHolder.get();
    }
    
    public static void closeConnection() {
        try {
            Connection conn = connectionHolder.get();
            if (conn != null) {
                conn.close();
            }
        } finally {
            connectionHolder.remove();  // 必须 remove！
        }
    }
}
```

### 5.2 用户会话信息传递

```java
public class UserContext {
    private static ThreadLocal<User> userHolder = new ThreadLocal<>();
    
    public static void setUser(User user) {
        userHolder.set(user);
    }
    
    public static User getUser() {
        return userHolder.get();
    }
    
    public static void clear() {
        userHolder.remove();  // 必须 remove！
    }
}
```

### 5.3 SimpleDateFormat（线程不安全问题）

```java
// 错误用法 - SimpleDateFormat 线程不安全
public class DateUtil {
    private static SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
    
    public static String format(Date date) {
        return sdf.format(date);  // 多线程下会出问题！
    }
}

// 正确用法 - 使用 ThreadLocal
public class DateUtil {
    private static ThreadLocal<SimpleDateFormat> dateFormat = 
        ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd"));
    
    public static String format(Date date) {
        return dateFormat.get().format(date);  // 线程安全
    }
}
```

### 5.4 事务管理

```java
public class TransactionManager {
    private static ThreadLocal<Boolean> transactionStatus = 
        ThreadLocal.withInitial(() -> false);
    
    public static void beginTransaction() {
        transactionStatus.set(true);
    }
    
    public static void commit() {
        // ... commit logic
        transactionStatus.remove();
    }
    
    public static void rollback() {
        // ... rollback logic
        transactionStatus.remove();
    }
    
    public static boolean isInTransaction() {
        return transactionStatus.get();
    }
}
```

---

## 6. 最佳实践

### 6.1 使用后必须 remove()

```java
// 推荐的使用模式
public void process() {
    try {
        threadLocal.set(value);
        // 业务逻辑
        doSomething();
    } finally {
        threadLocal.remove();  // 必须在 finally 中 remove！
    }
}
```

### 6.2 使用 static final 修饰

```java
// 推荐：使用 static final
private static final ThreadLocal<User> userThreadLocal = new ThreadLocal<>();

// 不推荐：非 static，每次创建新实例会导致更多内存泄漏风险
private ThreadLocal<User> userThreadLocal = new ThreadLocal<>();
```

### 6.3 线程池环境下的使用规范

```java
ExecutorService executor = Executors.newFixedThreadPool(10);

executor.execute(() -> {
    try {
        threadLocal.set(value);
        // 业务逻辑
    } finally {
        threadLocal.remove();  // 线程池中必须 remove！
    }
});
```

### 6.4 使用 InheritableThreadLocal（父子线程传递）

```java
// 如果需要在子线程中获取父线程的值
private static InheritableThreadLocal<User> userHolder = 
    new InheritableThreadLocal<>();

// 注意：线程池中 InheritableThreadLocal 无法正确工作
// 因为线程池的线程是复用的，不是新创建的子线程
// 解决方案：使用阿里的 TransmittableThreadLocal
```

### 6.5 自定义清理包装器

```java
public class ThreadLocalCleaner implements AutoCloseable {
    private final List<ThreadLocal<?>> threadLocals = new ArrayList<>();
    
    public <T> T set(ThreadLocal<T> threadLocal, T value) {
        threadLocal.set(value);
        threadLocals.add(threadLocal);
        return value;
    }
    
    @Override
    public void close() {
        for (ThreadLocal<?> tl : threadLocals) {
            tl.remove();
        }
    }
}

// 使用
try (ThreadLocalCleaner cleaner = new ThreadLocalCleaner()) {
    cleaner.set(threadLocal1, value1);
    cleaner.set(threadLocal2, value2);
    // 业务逻辑
}  // 自动清理所有 ThreadLocal
```

---

## 总结

| 特性 | 说明 |
|------|------|
| 数据结构 | Thread -> ThreadLocalMap -> Entry[] |
| Entry 的 key | **弱引用**（WeakReference） |
| Entry 的 value | **强引用** |
| 哈希冲突处理 | 线性探测法（开放地址法） |
| 内存泄漏原因 | key 被 GC 回收后，value 仍然存在 |
| 最大风险场景 | 线程池 + 没有 remove() |
| 最佳实践 | **使用后必须调用 remove()** |

---

## 参考资料

- JDK 源码：java.lang.ThreadLocal
- JDK 源码：java.lang.Thread
- 《Java 并发编程实战》
