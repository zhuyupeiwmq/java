package thread.threadlocal;

/**
 * ================================================================================================
 * ThreadLocal 源码深度分析
 * ================================================================================================
 *
 * 一、ThreadLocal 是什么？
 * ------------------------
 * ThreadLocal 是 Java 提供的线程本地变量机制，它为每个线程提供独立的变量副本，
 * 实现线程间数据隔离，避免多线程竞争问题。
 *
 * 二、核心数据结构
 * ------------------------
 * 1. Thread 类中持有 ThreadLocalMap 引用：
 *    ThreadLocal.ThreadLocalMap threadLocals = null;
 *
 * 2. ThreadLocalMap 是 ThreadLocal 的静态内部类：
 *    - 使用 Entry[] 数组存储数据
 *    - Entry 继承自 WeakReference<ThreadLocal<?>>
 *    - 采用开放地址法解决哈希冲突
 *
 * 3. Entry 结构（关键！）：
 *    static class Entry extends WeakReference<ThreadLocal<?>> {
 *        Object value;  // 实际存储的值，这是强引用！
 *        Entry(ThreadLocal<?> k, Object v) {
 *            super(k);  // key 是弱引用
 *            value = v; // value 是强引用
 *        }
 *    }
 *
 * 三、ThreadLocal 核心方法源码分析
 * --------------------------------
 *
 * 1. set(T value) 方法：
 *    public void set(T value) {
 *        Thread t = Thread.currentThread();
 *        ThreadLocalMap map = getMap(t);
 *        if (map != null) {
 *            map.set(this, value);  // this 是当前 ThreadLocal 对象作为 key
 *        } else {
 *            createMap(t, value);
 *        }
 *    }
 *
 * 2. get() 方法：
 *    public T get() {
 *        Thread t = Thread.currentThread();
 *        ThreadLocalMap map = getMap(t);
 *        if (map != null) {
 *            Entry e = map.getEntry(this);
 *            if (e != null) {
 *                @SuppressWarnings("unchecked")
 *                T result = (T)e.value;
 *                return result;
 *            }
 *        }
 *        return setInitialValue();
 *    }
 *
 * 3. remove() 方法：
 *    public void remove() {
 *        ThreadLocalMap m = getMap(Thread.currentThread());
 *        if (m != null) {
 *            m.remove(this);
 *        }
 *    }
 *
 * 四、引用关系图解
 * --------------------------------
 *
 *   栈内存                                堆内存
 *  ┌─────────┐
 *  │ThreadLocal│ ──强引用──→ ┌──────────────────┐
 *  │  变量     │              │ ThreadLocal 对象  │
 *  └─────────┘              └──────────────────┘
 *                                    ↑
 *                                  弱引用(key)
 *                                    │
 *  ┌─────────┐              ┌──────────────────┐
 *  │ Thread  │ ──强引用──→  │ ThreadLocalMap   │
 *  │ 对象    │              │   ┌───────────┐  │
 *  └─────────┘              │   │  Entry    │  │
 *                           │   │ key(弱引用)│  │
 *                           │   │value(强引用)│ ──→ 实际存储的对象
 *                           │   └───────────┘  │
 *                           └──────────────────┘
 *
 * 五、为什么使用弱引用作为 Key？
 * --------------------------------
 * 如果使用强引用：当 ThreadLocal 变量被置为 null 后，由于 Entry 中的 key 仍然
 * 强引用着 ThreadLocal 对象，导致 ThreadLocal 对象无法被 GC 回收。
 *
 * 使用弱引用：当 ThreadLocal 变量被置为 null 后，在下次 GC 时，ThreadLocal
 * 对象会被回收，Entry 的 key 变为 null（这就是所谓的"stale entry"）。
 *
 * 六、内存泄漏的根本原因
 * --------------------------------
 * 虽然 key 使用弱引用可以让 ThreadLocal 对象被回收，但是：
 * 1. Entry 的 value 是强引用，不会被回收！
 * 2. Entry 对象本身也不会被回收！
 * 3. 只要 Thread 存活，ThreadLocalMap 就存活，Entry 就存活，value 就存活！
 *
 * 特别是在使用线程池时：
 * - 线程池中的线程会被复用，长期存活
 * - 如果不手动调用 remove()，value 会一直存在
 * - 造成内存泄漏！
 *
 * 七、ThreadLocalMap 的清理机制
 * --------------------------------
 * ThreadLocalMap 在 get()、set()、remove() 操作时会尝试清理 stale entry：
 * - expungeStaleEntry(): 清理指定位置的过期 Entry
 * - cleanSomeSlots(): 启发式清理部分 slot
 * - expungeStaleEntries(): 清理所有过期 Entry
 *
 * 但这些清理是不确定的、延迟的，无法保证及时清理！
 *
 * 八、最佳实践
 * --------------------------------
 * 1. 使用后必须调用 remove() 方法！
 * 2. ThreadLocal 变量建议声明为 static final
 * 3. 使用 try-finally 确保 remove() 被调用
 * 4. 在线程池场景中特别注意
 *
 * @author ThreadLocal Analysis
 */
public class ThreadLocalAnalysis {

    public static void main(String[] args) {
        System.out.println("=".repeat(80));
        System.out.println("ThreadLocal 源码分析示例");
        System.out.println("=".repeat(80));
        System.out.println();

        // 基本使用示例
        demonstrateBasicUsage();

        // 查看 Thread 中的 ThreadLocalMap
        demonstrateInternalStructure();
    }

    /**
     * 演示 ThreadLocal 基本使用
     */
    private static void demonstrateBasicUsage() {
        System.out.println("【1. ThreadLocal 基本使用】");
        System.out.println("-".repeat(40));

        ThreadLocal<String> threadLocal = new ThreadLocal<>();

        // 主线程设置值
        threadLocal.set("Main Thread Value");
        System.out.println("主线程设置值: " + threadLocal.get());

        // 新线程有自己独立的副本
        Thread thread = new Thread(() -> {
            threadLocal.set("New Thread Value");
            System.out.println("新线程设置值: " + threadLocal.get());
            threadLocal.remove(); // 使用完毕必须 remove
        });
        thread.start();

        try {
            thread.join();
        } catch (InterruptedException e) {
            e.printStackTrace();
        }

        // 主线程的值不受影响
        System.out.println("主线程值未变: " + threadLocal.get());
        threadLocal.remove(); // 主线程也要 remove

        System.out.println();
    }

    /**
     * 演示 ThreadLocal 内部结构
     */
    private static void demonstrateInternalStructure() {
        System.out.println("【2. ThreadLocal 内部结构】");
        System.out.println("-".repeat(40));

        // 多个 ThreadLocal 共享一个 ThreadLocalMap
        ThreadLocal<String> tl1 = new ThreadLocal<>();
        ThreadLocal<Integer> tl2 = new ThreadLocal<>();
        ThreadLocal<Double> tl3 = new ThreadLocal<>();

        tl1.set("String Value");
        tl2.set(100);
        tl3.set(3.14);

        System.out.println("一个线程可以有多个 ThreadLocal:");
        System.out.println("  ThreadLocal<String>: " + tl1.get());
        System.out.println("  ThreadLocal<Integer>: " + tl2.get());
        System.out.println("  ThreadLocal<Double>: " + tl3.get());
        System.out.println();
        System.out.println("数据结构: Thread -> ThreadLocalMap -> Entry[]");
        System.out.println("  每个 Entry 的 key 是 ThreadLocal 对象（弱引用）");
        System.out.println("  每个 Entry 的 value 是实际存储的值（强引用）");

        // 清理
        tl1.remove();
        tl2.remove();
        tl3.remove();

        System.out.println();
    }
}
