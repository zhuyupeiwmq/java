# ThreadLocal 深入源码分析及内存泄漏风险

## 一、ThreadLocal 概述

ThreadLocal 是 Java 提供的线程本地变量，它为每个线程提供独立的变量副本，实现线程隔离。每个线程都可以独立地改变自己的副本，而不会影响其他线程的副本。

## 二、ThreadLocal 核心源码分析

### 2.1 ThreadLocal 类结构

```java
public class ThreadLocal<T> {
    // 用于计算 threadLocalHashCode 的原子整数
    private static AtomicInteger nextHashCode = new AtomicInteger();
    
    // Hash 增量，使用黄金分割数来减少哈希冲突
    private static final int HASH_INCREMENT = 0x61c88647;
    
    // 当前 ThreadLocal 的 hashCode
    private final int threadLocalHashCode = nextHashCode();
    
    private static int nextHashCode() {
        return nextHashCode.getAndAdd(HASH_INCREMENT);
    }
}
```

### 2.2 Thread 类中的 ThreadLocalMap

```java
public class Thread implements Runnable {
    // 每个线程持有的 ThreadLocalMap
    ThreadLocal.ThreadLocalMap threadLocals = null;
    
    // 用于 InheritableThreadLocal 的 map
    ThreadLocal.ThreadLocalMap inheritableThreadLocals = null;
}
```

### 2.3 ThreadLocalMap 内部结构（关键！）

```java
static class ThreadLocalMap {
    // Entry 继承 WeakReference<ThreadLocal<?>>
    // 这是内存泄漏的关键点！
    static class Entry extends WeakReference<ThreadLocal<?>> {
        Object value;  // 强引用！
        
        Entry(ThreadLocal<?> k, Object v) {
            super(k);  // key 是弱引用
            value = v; // value 是强引用
        }
    }
    
    private Entry[] table;
    private int size = 0;
    private int threshold;
}
```

### 2.4 set() 方法源码

```java
public void set(T value) {
    Thread t = Thread.currentThread();
    ThreadLocalMap map = getMap(t);
    if (map != null) {
        map.set(this, value);  // this 是 ThreadLocal 对象
    } else {
        createMap(t, value);
    }
}

ThreadLocalMap getMap(Thread t) {
    return t.threadLocals;
}

void createMap(Thread t, T firstValue) {
    t.threadLocals = new ThreadLocalMap(this, firstValue);
}
```

### 2.5 get() 方法源码

```java
public T get() {
    Thread t = Thread.currentThread();
    ThreadLocalMap map = getMap(t);
    if (map != null) {
        // 使用 this（ThreadLocal 对象）作为 key 获取 Entry
        ThreadLocalMap.Entry e = map.getEntry(this);
        if (e != null) {
            @SuppressWarnings("unchecked")
            T result = (T) e.value;
            return result;
        }
    }
    return setInitialValue();
}
```

### 2.6 remove() 方法源码

```java
public void remove() {
    ThreadLocalMap m = getMap(Thread.currentThread());
    if (m != null) {
        m.remove(this);
    }
}
```

## 三、数据结构关系图

```
Thread 对象
    |
    +-- threadLocals (ThreadLocalMap)
            |
            +-- Entry[] table
                    |
                    +-- Entry[0]: key(弱引用)->ThreadLocal1, value(强引用)->Object1
                    +-- Entry[1]: key(弱引用)->ThreadLocal2, value(强引用)->Object2
                    +-- ...
```

## 四、内存泄漏原因深入分析

### 4.1 引用链分析

正常情况下的引用链：
```
栈中引用 -> ThreadLocal 对象 (强引用)
Thread -> ThreadLocalMap -> Entry -> key(弱引用) -> ThreadLocal 对象
                                  -> value(强引用) -> 实际存储对象
```

### 4.2 为什么使用弱引用作为 Key？

JDK 设计者使用弱引用的目的是为了在 ThreadLocal 对象被外部不再使用时（即栈中引用被置为 null），
可以让 GC 回收 ThreadLocal 对象。

**但问题在于：Entry 的 value 仍然是强引用！**

### 4.3 内存泄漏发生条件

当以下条件同时满足时，会发生内存泄漏：

1. **ThreadLocal 对象被置为 null**（栈引用消失）
2. **线程仍然存活**（特别是线程池中的核心线程）
3. **没有调用 ThreadLocal.remove()**

此时：
- ThreadLocal 对象被 GC 回收（因为是弱引用）
- Entry 的 key 变为 null
- **Entry 的 value 无法被回收！**（因为是强引用，且有引用链：Thread -> ThreadLocalMap -> Entry -> value）

### 4.4 引用链图解

```
内存泄漏时的状态：

Thread (存活)
    |
    +-- threadLocals (ThreadLocalMap)
            |
            +-- Entry[] table
                    |
                    +-- Entry: key = null (ThreadLocal已被GC)
                              value -> 大对象 (无法回收！！！)
```

## 五、ThreadLocal 使用场景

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
        Connection conn = connectionHolder.get();
        if (conn != null) {
            try {
                conn.close();
            } catch (SQLException e) {
                e.printStackTrace();
            }
        }
        connectionHolder.remove(); // 重要！
    }
}
```

### 5.2 用户会话信息存储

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
        userHolder.remove(); // 重要！
    }
}
```

### 5.3 SimpleDateFormat 线程安全

```java
// SimpleDateFormat 不是线程安全的，使用 ThreadLocal 保证线程安全
public class DateFormatUtil {
    private static ThreadLocal<SimpleDateFormat> dateFormatHolder = 
        ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));
    
    public static String format(Date date) {
        return dateFormatHolder.get().format(date);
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
    
    public static boolean isInTransaction() {
        return transactionStatus.get();
    }
    
    public static void endTransaction() {
        transactionStatus.remove(); // 重要！
    }
}
```

## 六、使用注意事项

### 6.1 必须调用 remove()

```java
// 错误示例
public void process() {
    threadLocal.set(new BigObject());
    // 处理业务逻辑
    // 忘记调用 remove() - 内存泄漏风险！
}

// 正确示例
public void process() {
    try {
        threadLocal.set(new BigObject());
        // 处理业务逻辑
    } finally {
        threadLocal.remove(); // 必须清理！
    }
}
```

### 6.2 线程池中使用特别危险

线程池中的线程是复用的，如果不清理 ThreadLocal，会导致：
1. 内存泄漏
2. 数据污染（下一个任务获取到上一个任务的数据）

### 6.3 建议使用静态变量

```java
// 推荐
private static final ThreadLocal<User> userThreadLocal = new ThreadLocal<>();

// 不推荐
private ThreadLocal<User> userThreadLocal = new ThreadLocal<>();
```

## 七、JDK 源码中的清理机制

ThreadLocalMap 在 `get()`, `set()`, `remove()` 时会尝试清理 stale entries（key 为 null 的 Entry）：

```java
// expungeStaleEntry 方法会清理废弃的 Entry
private int expungeStaleEntry(int staleSlot) {
    Entry[] tab = table;
    int len = tab.length;
    
    // 清理当前 slot
    tab[staleSlot].value = null;
    tab[staleSlot] = null;
    size--;
    
    // 继续清理后续可能的废弃 Entry
    // ...
}
```

**但这种清理是被动的、不完全的，不能依赖它！**

## 八、最佳实践总结

1. **始终在 finally 块中调用 remove()**
2. **ThreadLocal 声明为 static final**
3. **使用 try-with-resources 模式封装**
4. **在线程池任务开始和结束时清理**
5. **使用框架提供的 ThreadLocal 管理机制**（如 Spring 的 RequestContextHolder）

## 九、参考

- JDK 源码: java.lang.ThreadLocal
- JDK 源码: java.lang.Thread
- 《Java并发编程实战》
- 《深入理解Java虚拟机》
