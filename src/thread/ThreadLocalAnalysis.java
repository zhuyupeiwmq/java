package thread;

import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ====================================================================
 * ThreadLocal 深入源码分析及内存泄漏风险详解
 * ====================================================================
 * 
 * 一、ThreadLocal 核心概念
 * ====================================================================
 * ThreadLocal 提供线程局部变量，每个线程都有自己独立的变量副本，
 * 实现线程间的数据隔离，避免多线程并发访问共享变量时的同步问题。
 * 
 * 
 * 二、ThreadLocal 核心源码分析
 * ====================================================================
 * 
 * 2.1 关键数据结构
 * -----------------
 * 
 * Thread 类中持有 ThreadLocalMap:
 * 
 *     public class Thread implements Runnable {
 *         // 每个线程持有自己的 ThreadLocalMap
 *         ThreadLocal.ThreadLocalMap threadLocals = null;
 *         // 用于 InheritableThreadLocal
 *         ThreadLocal.ThreadLocalMap inheritableThreadLocals = null;
 *     }
 * 
 * ThreadLocalMap 是 ThreadLocal 的静态内部类:
 * 
 *     static class ThreadLocalMap {
 *         // Entry 继承 WeakReference，key 是弱引用
 *         static class Entry extends WeakReference<ThreadLocal<?>> {
 *             Object value;  // value 是强引用
 *             
 *             Entry(ThreadLocal<?> k, Object v) {
 *                 super(k);  // key 作为弱引用存储
 *                 value = v;  // value 作为强引用存储
 *             }
 *         }
 *         
 *         private Entry[] table;  // 底层数组存储
 *         private int size = 0;
 *         private int threshold;  // 扩容阈值
 *     }
 * 
 * 
 * 2.2 set() 方法源码分析
 * ----------------------
 * 
 *     public void set(T value) {
 *         Thread t = Thread.currentThread();
 *         ThreadLocalMap map = getMap(t);  // 获取当前线程的 ThreadLocalMap
 *         if (map != null) {
 *             map.set(this, value);  // this 就是 ThreadLocal 对象作为 key
 *         } else {
 *             createMap(t, value);   // 首次使用，创建 ThreadLocalMap
 *         }
 *     }
 *     
 *     ThreadLocalMap getMap(Thread t) {
 *         return t.threadLocals;  // 返回线程的 threadLocals 字段
 *     }
 *     
 *     void createMap(Thread t, T firstValue) {
 *         t.threadLocals = new ThreadLocalMap(this, firstValue);
 *     }
 * 
 * 
 * 2.3 get() 方法源码分析
 * ----------------------
 * 
 *     public T get() {
 *         Thread t = Thread.currentThread();
 *         ThreadLocalMap map = getMap(t);
 *         if (map != null) {
 *             // 以当前 ThreadLocal 对象为 key 获取 Entry
 *             ThreadLocalMap.Entry e = map.getEntry(this);
 *             if (e != null) {
 *                 @SuppressWarnings("unchecked")
 *                 T result = (T)e.value;
 *                 return result;
 *             }
 *         }
 *         return setInitialValue();  // 未找到则初始化
 *     }
 * 
 * 
 * 2.4 remove() 方法源码分析
 * -------------------------
 * 
 *     public void remove() {
 *         ThreadLocalMap m = getMap(Thread.currentThread());
 *         if (m != null) {
 *             m.remove(this);  // 移除当前 ThreadLocal 对应的 Entry
 *         }
 *     }
 * 
 * 
 * 三、ThreadLocal 使用场景
 * ====================================================================
 * 
 * 3.1 数据库连接管理 - 保证同一线程使用同一连接
 * 3.2 Session 管理 - Web 应用中存储用户会话信息
 * 3.3 事务管理 - Spring 的事务管理基于 ThreadLocal
 * 3.4 日期格式化 - SimpleDateFormat 非线程安全，每个线程一个实例
 * 3.5 用户上下文传递 - 在调用链中传递用户信息
 * 
 * 
 * 四、内存泄漏原因深度分析
 * ====================================================================
 * 
 * 4.1 引用链分析
 * --------------
 * 
 *     Thread -> ThreadLocalMap -> Entry[] -> Entry
 *                                              ↓
 *                                     key (WeakReference<ThreadLocal>)
 *                                     value (强引用)
 * 
 * 关键点：
 * - Entry 的 key 是对 ThreadLocal 的弱引用
 * - Entry 的 value 是对实际存储对象的强引用
 * 
 * 
 * 4.2 内存泄漏发生条件
 * --------------------
 * 
 * 当同时满足以下条件时，会发生内存泄漏：
 * 
 * 1) ThreadLocal 对象被置为 null（没有强引用指向它）
 * 2) 由于是弱引用，GC 会回收 ThreadLocal 对象
 * 3) 此时 Entry 的 key 变为 null，但 value 仍然是强引用
 * 4) 如果线程长时间运行（如线程池中的线程），Entry 无法被清理
 * 5) value 对象无法被 GC 回收，造成内存泄漏
 * 
 *     Entry 状态变化：
 *     Entry(key=ThreadLocal对象, value=数据)  -- GC后 -->  Entry(key=null, value=数据)
 *                                                            ↑
 *                                                       这就是"脏Entry"
 * 
 * 
 * 4.3 为什么 key 设计为弱引用？
 * ----------------------------
 * 
 * 如果 key 是强引用：
 * - ThreadLocal 对象永远不会被回收
 * - 必须等线程结束才能回收
 * - 在线程池场景下，线程复用，永远不会回收
 * 
 * 设计为弱引用的好处：
 * - ThreadLocal 对象可以被及时回收
 * - 虽然 value 可能泄漏，但至少 key 不会泄漏
 * - JDK 在 get/set/remove 时会清理 key 为 null 的 Entry
 * 
 * 
 * 4.4 JDK 的补救措施（expungeStaleEntry）
 * ---------------------------------------
 * 
 * ThreadLocalMap 在以下操作时会清理"脏 Entry"：
 * 
 *     private int expungeStaleEntry(int staleSlot) {
 *         Entry[] tab = table;
 *         int len = tab.length;
 *         
 *         // 清理当前位置的脏 Entry
 *         tab[staleSlot].value = null;  // 断开 value 的强引用
 *         tab[staleSlot] = null;
 *         size--;
 *         
 *         // 继续清理后续的脏 Entry
 *         // ... 省略部分代码
 *     }
 * 
 * 但这种清理是"惰性"的，只有在调用 get/set/remove 时才会触发！
 * 如果线程一直不操作 ThreadLocal，脏 Entry 就一直存在。
 * 
 * 
 * 五、使用注意点
 * ====================================================================
 * 
 * 5.1 必须在 finally 块中调用 remove()
 * 5.2 避免存储大对象
 * 5.3 注意线程池场景下的数据残留
 * 5.4 使用 static final 修饰 ThreadLocal
 * 5.5 使用 InheritableThreadLocal 注意子线程池场景
 * 
 */
public class ThreadLocalAnalysis {
    
    // ====================================================================
    // 示例1：正确的使用方式
    // ====================================================================
    
    /**
     * 最佳实践：使用 static final 修饰
     * 
     * 原因：
     * 1. static：保证全局只有一个 ThreadLocal 实例，避免重复创建
     * 2. final：防止被重新赋值，避免引用丢失
     */
    private static final ThreadLocal<String> USER_CONTEXT = new ThreadLocal<>();
    
    /**
     * 正确使用示例：try-finally 确保 remove
     */
    public static void correctUsage() {
        try {
            USER_CONTEXT.set("user-123");
            // 业务逻辑
            String user = USER_CONTEXT.get();
            System.out.println("当前用户: " + user);
        } finally {
            // 必须在 finally 中调用 remove，确保一定被执行
            USER_CONTEXT.remove();
        }
    }
    
    
    // ====================================================================
    // 示例2：演示内存泄漏场景 - 线程池 + 不调用 remove
    // ====================================================================
    
    /**
     * 模拟大对象，用于演示内存泄漏
     */
    static class BigObject {
        private byte[] data = new byte[1024 * 1024]; // 1MB
        private String name;
        
        public BigObject(String name) {
            this.name = name;
        }
        
        @Override
        protected void finalize() throws Throwable {
            System.out.println("BigObject [" + name + "] 被回收");
            super.finalize();
        }
    }
    
    /**
     * 内存泄漏示例：线程池 + ThreadLocal + 不调用 remove
     * 
     * 问题分析：
     * 1. 线程池中的线程是复用的，不会销毁
     * 2. 每次任务执行后，ThreadLocal 中的数据不会被清理
     * 3. 如果 ThreadLocal 引用丢失，Entry.key 变为 null
     * 4. 但 Entry.value (BigObject) 仍被强引用，无法回收
     * 
     * 引用链：
     * ThreadPool -> Worker(Thread) -> ThreadLocalMap -> Entry[] -> Entry
     *                                                               ↓
     *                                                      key=null, value=BigObject(1MB)
     */
    public static void memoryLeakDemo() throws InterruptedException {
        System.out.println("\n===== 内存泄漏演示 =====");
        
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        for (int i = 0; i < 100; i++) {
            final int taskId = i;
            executor.submit(() -> {
                // 每次创建新的 ThreadLocal（错误用法！）
                ThreadLocal<BigObject> localData = new ThreadLocal<>();
                localData.set(new BigObject("Task-" + taskId));
                
                // 使用数据
                BigObject obj = localData.get();
                System.out.println(Thread.currentThread().getName() + " 处理: " + obj.name);
                
                // ！！！没有调用 remove() ！！！
                // ！！！localData 引用丢失后，Entry.key 被 GC，但 value 泄漏 ！！！
                
                localData = null; // 引用置空，但 value 仍在 ThreadLocalMap 中
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        // 尝试触发 GC
        System.gc();
        Thread.sleep(1000);
        
        System.out.println("注意：由于线程复用，BigObject 可能无法被回收！");
    }
    
    
    // ====================================================================
    // 示例3：正确使用 - 线程池场景
    // ====================================================================
    
    private static final ThreadLocal<BigObject> THREAD_LOCAL_DATA = new ThreadLocal<>();
    
    /**
     * 正确使用示例：线程池 + try-finally + remove
     */
    public static void correctUsageWithThreadPool() throws InterruptedException {
        System.out.println("\n===== 正确使用演示 =====");
        
        ExecutorService executor = Executors.newFixedThreadPool(5);
        
        for (int i = 0; i < 100; i++) {
            final int taskId = i;
            executor.submit(() -> {
                try {
                    THREAD_LOCAL_DATA.set(new BigObject("Task-" + taskId));
                    
                    // 使用数据
                    BigObject obj = THREAD_LOCAL_DATA.get();
                    System.out.println(Thread.currentThread().getName() + " 处理: " + obj.name);
                    
                } finally {
                    // ✓ 正确：在 finally 中调用 remove
                    THREAD_LOCAL_DATA.remove();
                }
            });
        }
        
        executor.shutdown();
        executor.awaitTermination(10, TimeUnit.SECONDS);
        
        System.gc();
        Thread.sleep(1000);
        
        System.out.println("正确使用：BigObject 可以被正常回收！");
    }
    
    
    // ====================================================================
    // 示例4：线程池数据残留问题
    // ====================================================================
    
    private static final ThreadLocal<String> REQUEST_ID = new ThreadLocal<>();
    
    /**
     * 数据残留问题演示
     * 
     * 问题：线程池中的线程是复用的，如果不清理 ThreadLocal，
     *      下一个任务可能读取到上一个任务的数据！
     */
    public static void dataResidueDemo() throws InterruptedException {
        System.out.println("\n===== 数据残留问题演示 =====");
        
        ExecutorService executor = Executors.newFixedThreadPool(1); // 单线程池
        
        // 第一个任务：设置数据但不清理
        executor.submit(() -> {
            REQUEST_ID.set("REQ-001");
            System.out.println("任务1 设置: " + REQUEST_ID.get());
            // 忘记调用 remove()
        });
        
        Thread.sleep(100);
        
        // 第二个任务：没有设置数据，但能读取到！
        executor.submit(() -> {
            // 预期是 null，但实际可能是 "REQ-001"
            String id = REQUEST_ID.get();
            System.out.println("任务2 读取到: " + id + " (预期是 null!)");
            
            // 可能基于错误的数据进行业务处理！
            if (id != null) {
                System.out.println("危险！任务2 读取到了任务1 的数据！");
            }
        });
        
        Thread.sleep(100);
        executor.shutdown();
    }
    
    
    // ====================================================================
    // 示例5：最佳实践 - 工具类封装
    // ====================================================================
    
    /**
     * 用户上下文持有者 - 最佳实践示例
     */
    public static class UserContextHolder {
        private static final ThreadLocal<UserContext> CONTEXT = new ThreadLocal<>();
        
        public static void set(UserContext context) {
            CONTEXT.set(context);
        }
        
        public static UserContext get() {
            return CONTEXT.get();
        }
        
        /**
         * 必须提供 clear 方法，并在文档中强调使用
         */
        public static void clear() {
            CONTEXT.remove();
        }
        
        /**
         * 提供便捷的执行方式，自动清理
         */
        public static void executeWithContext(UserContext context, Runnable task) {
            try {
                set(context);
                task.run();
            } finally {
                clear(); // 自动清理
            }
        }
    }
    
    public static class UserContext {
        private String userId;
        private String userName;
        
        public UserContext(String userId, String userName) {
            this.userId = userId;
            this.userName = userName;
        }
        
        @Override
        public String toString() {
            return "UserContext{userId='" + userId + "', userName='" + userName + "'}";
        }
    }
    
    
    // ====================================================================
    // 示例6：InheritableThreadLocal - 父子线程传递
    // ====================================================================
    
    private static final InheritableThreadLocal<String> INHERITABLE_DATA = new InheritableThreadLocal<>();
    
    /**
     * InheritableThreadLocal 演示
     * 
     * 特点：子线程可以继承父线程的 ThreadLocal 值
     * 注意：只在子线程创建时复制，后续父线程修改不会影响子线程
     */
    public static void inheritableDemo() throws InterruptedException {
        System.out.println("\n===== InheritableThreadLocal 演示 =====");
        
        INHERITABLE_DATA.set("父线程数据");
        System.out.println("父线程设置: " + INHERITABLE_DATA.get());
        
        Thread child = new Thread(() -> {
            System.out.println("子线程读取: " + INHERITABLE_DATA.get()); // 可以读取到
        });
        
        child.start();
        child.join();
        
        // 注意：使用线程池时，InheritableThreadLocal 可能有问题！
        System.out.println("警告：线程池中的线程只在创建时继承，复用时不会重新继承！");
    }
    
    
    // ====================================================================
    // 主方法：运行所有演示
    // ====================================================================
    
    public static void main(String[] args) throws InterruptedException {
        System.out.println("====================================================================");
        System.out.println("              ThreadLocal 深入分析与内存泄漏演示");
        System.out.println("====================================================================");
        
        // 1. 正确使用示例
        correctUsage();
        
        // 2. 数据残留问题演示
        dataResidueDemo();
        Thread.sleep(500);
        
        // 3. InheritableThreadLocal 演示
        inheritableDemo();
        
        // 4. 最佳实践演示
        System.out.println("\n===== 最佳实践演示 =====");
        UserContextHolder.executeWithContext(
            new UserContext("U001", "张三"),
            () -> {
                System.out.println("当前用户上下文: " + UserContextHolder.get());
            }
        );
        
        // 5. 正确的线程池使用
        correctUsageWithThreadPool();
        
        // 6. 内存泄漏演示（放在最后，因为会创建大量对象）
        // 取消注释以运行内存泄漏演示
        // memoryLeakDemo();
        
        System.out.println("\n====================================================================");
        System.out.println("                           演示结束");
        System.out.println("====================================================================");
        
        printSummary();
    }
    
    /**
     * 打印总结
     */
    private static void printSummary() {
        System.out.println("\n");
        System.out.println("╔══════════════════════════════════════════════════════════════════╗");
        System.out.println("║                   ThreadLocal 使用总结                            ║");
        System.out.println("╠══════════════════════════════════════════════════════════════════╣");
        System.out.println("║ 内存泄漏原因:                                                     ║");
        System.out.println("║   1. Entry 的 key 是弱引用，value 是强引用                        ║");
        System.out.println("║   2. ThreadLocal 被 GC 后，key=null，但 value 仍存在              ║");
        System.out.println("║   3. 线程池中线程长期存活，导致 value 无法被回收                  ║");
        System.out.println("╠══════════════════════════════════════════════════════════════════╣");
        System.out.println("║ 避免内存泄漏:                                                     ║");
        System.out.println("║   1. 使用 static final 修饰 ThreadLocal                          ║");
        System.out.println("║   2. 在 finally 块中调用 remove()                                 ║");
        System.out.println("║   3. 使用完毕后立即清理                                           ║");
        System.out.println("║   4. 避免存储大对象                                               ║");
        System.out.println("╠══════════════════════════════════════════════════════════════════╣");
        System.out.println("║ 最佳实践:                                                         ║");
        System.out.println("║   try {                                                          ║");
        System.out.println("║       threadLocal.set(value);                                    ║");
        System.out.println("║       // 业务逻辑                                                ║");
        System.out.println("║   } finally {                                                    ║");
        System.out.println("║       threadLocal.remove();  // 必须清理！                       ║");
        System.out.println("║   }                                                              ║");
        System.out.println("╚══════════════════════════════════════════════════════════════════╝");
    }
}
