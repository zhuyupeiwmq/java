## ThreadLocal 源码机制、使用场景、注意点与 OOM 风险（含可运行示例）

### 1. ThreadLocal 到底“存”在哪？

很多人误以为 ThreadLocal “把值存进了 ThreadLocal 对象里”。实际上**值存在线程对象 `Thread` 里**。

在 HotSpot/OpenJDK 中（JDK8~JDK21 思路一致）：

- 每个 `Thread` 里都有一个 `ThreadLocal.ThreadLocalMap threadLocals`
- `ThreadLocal` 只是一个“key/访问入口”
- `ThreadLocalMap` 负责真正保存 **(ThreadLocal -> value)** 的映射

因此 ThreadLocal 的本质是：**以线程为维度的 Map（线程私有变量）**。

---

### 2. 核心源码路径（概念级拆解）

#### 2.1 `ThreadLocal.get()`

逻辑要点：

- `Thread t = Thread.currentThread()`
- `ThreadLocalMap map = t.threadLocals`
- 若 `map` 不为空，尝试用当前 `ThreadLocal` 作为 key 找 entry
- 找不到则：
  - 调用 `initialValue()`（或 `withInitial(...)` 提供的 Supplier）
  - 然后 `set(...)` 把初始值放进去

结论：`get()` 不只是读取，也可能**隐式写入**（初始化）。

#### 2.2 `ThreadLocal.set(value)`

逻辑要点：

- 取到当前线程的 `ThreadLocalMap`
- 若 map 为空，创建 `ThreadLocalMap` 并挂到 `Thread.threadLocals`
- 然后 `map.set(this, value)`

#### 2.3 `ThreadLocal.remove()`

逻辑要点：

- 在当前线程 map 中删除当前 `ThreadLocal` 对应 entry
- 触发一定程度的清理（stale entry 清理）

结论：**remove 是“释放/解除绑定”的关键**，尤其在线程池线程中。

---

### 3. ThreadLocalMap 为什么是“弱引用 key”？

`ThreadLocalMap.Entry` 继承自 `WeakReference<ThreadLocal<?>>`：

- **key（ThreadLocal）是弱引用**
- **value（你塞进去的对象）是强引用**

好处：

- 当业务代码不再持有某个 `ThreadLocal`（key）时，GC 可以回收这个 key

但是隐患：

- key 被 GC 回收后，entry 会变成 `key == null` 的“**stale entry**”
- **value 仍是强引用**，仍被 `ThreadLocalMap` 持有
- 如果线程是长期存活的（线程池线程、容器工作线程），value 可能一直不释放

因此：弱引用 key 并不能自动保证 value 及时释放，它只能避免“key 本身”泄漏。

---

### 4. 为什么会有内存溢出（OOM）风险？

ThreadLocal 的 OOM 风险通常来自这两类：

#### 4.1 忘记 remove：线程长期存活 + value 很大/累积增长

在线程池中，线程的生命周期往往跟 JVM 一样长。你在某个请求/任务里 `set()` 了一个大对象（比如大数组、缓存、ORM Session、byte[]、Big Map），如果不 `remove()`：

- 这个 value 会被该线程一直持有（直到线程结束）
- 线程池线程越多，被持有的大对象越多
- 很容易把堆撑爆

典型现象：

- Old Gen 占用居高不下
- Full GC 频繁但回收不掉（对象仍可达：Thread -> ThreadLocalMap -> value）

#### 4.2 stale entry：key 已回收，但 value 仍被 ThreadLocalMap 持有

当 ThreadLocal 实例不再被强引用：

- key 会被 GC 回收（弱引用）
- 但 entry 的 value 仍留在 map 里
- 这些 stale entry 需要在**后续对 ThreadLocalMap 的 set/get/remove** 操作中被“顺带清理”

如果线程长期存活、且后续很少触发清理，value 可能滞留很久。

> 说明：JDK 的实现会在 set/get 时做一定概率/一定范围的清理，并不保证立刻清掉所有 stale entry；因此在“长生命周期线程 + 大 value”下仍有风险。

---

### 5. 什么时候会真的 OOM？（可落地的场景）

#### 场景 A：线程池 + 每个线程塞一个大对象（不 remove）

例如：

- 线程池 50 个线程
- 每个线程 `ThreadLocal` 持有 10MB byte[]

那么仅这一项就需要约 500MB 堆空间。如果 JVM `-Xmx256m`，基本必 OOM。

仓库示例：`src/thread/ThreadLocalLeakDemo.java`

#### 场景 B：ThreadLocal 里放了“会增长的容器”，只增不清

例如 ThreadLocal 里放 `Map/List/StringBuilder`，每个请求往里追加数据但不清空：

- 单线程上这个容器会不断膨胀
- 线程池多个线程一起膨胀
- 最终 OOM

这种比“每次替换成新对象”更危险。

#### 场景 C：容器/应用热部署（更隐蔽）

在应用服务器中（Tomcat 等）：

- 工作线程由容器线程池持有，跨应用生命周期存在
- 如果 ThreadLocal 的 value 引用了应用 ClassLoader（或其加载的类/对象图）
- 旧应用卸载/热部署后，线程仍持有旧 value，导致 **类卸载不了**（Metaspace/堆泄漏）

这类问题往往不是立刻 OOM，而是随着多次部署逐渐膨胀直至 OOM。

---

### 6. 如何避免？

最重要的就一句：**用完必须 remove（通常放在 finally）**。

#### 6.1 try/finally 模式（最通用）

```java
try {
  TL.set(value);
  // do work
} finally {
  TL.remove();
}
```

#### 6.2 try-with-resources 封装（更不易忘）

把 `set + remove` 包成一个 `AutoCloseable`，用 try-with-resources 自动清理。

仓库示例：`src/thread/ThreadLocalScope.java`

#### 6.3 不要在 ThreadLocal 里放“大而重”的对象图

- 不要放大数组/大集合/缓存/数据库连接/ORM Session（除非非常明确生命周期）
- 如果一定要放，必须有严格的清理策略（remove + 容器 clear）

#### 6.4 线程池场景格外谨慎

- 线程池线程会复用，所以 ThreadLocal 的“线程上下文”会跨任务残留
- 既有**内存问题**，也有**数据串扰/安全问题**（如把 userId 放 ThreadLocal）

仓库示例：`src/thread/ThreadLocalContextLeakDemo.java` 展示了“脏数据”如何出现以及如何修复。

---

### 7. 本仓库可运行示例（建议命令）

#### 7.1 复现 OOM（不 remove）

在仓库根目录执行（先编译，见下）：

```bash
java -Xmx256m -Dthreads=40 -Dmb=10 -Dremove=false thread.ThreadLocalLeakDemo
```

#### 7.2 修复（remove）

```bash
java -Xmx256m -Dthreads=40 -Dmb=10 -Dremove=true thread.ThreadLocalLeakDemo
```

#### 7.3 复现线程池脏数据（不 remove）

```bash
java thread.ThreadLocalContextLeakDemo
```

---

### 8. 一句话总结

ThreadLocal 本身不是“内存泄漏的元凶”，真正的风险来自：

- **线程生命周期很长（线程池/容器线程）**
- **value 生命周期管理不当（忘记 remove / 容器增长 / 引用重对象图）**

所以最佳实践就是：**把 remove 当成和 set 同等重要的一步**（最好强制写进 finally/try-with-resources）。

