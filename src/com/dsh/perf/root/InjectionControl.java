package com.dsh.perf.root;

/**
 * 可选接口：引擎若支持中途取消注入，则由向导在只读内核脉冲发现新致命异常时调用。
 * 不支持取消的引擎只能等本次调用返回后标记失败并清理；不能假装已经中止。
 */
interface InjectionControl {
    /** @return true 表示本次取消请求已交给引擎；不表示注入已经停止或系统已回滚。 */
    boolean cancelInjection();
}
