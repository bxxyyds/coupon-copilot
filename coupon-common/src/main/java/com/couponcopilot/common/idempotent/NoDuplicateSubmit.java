package com.couponcopilot.common.idempotent;

import com.couponcopilot.common.context.UserRole;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 同一操作并发互斥；携带 X-Idempotent-Key 时额外复用成功结果。 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface NoDuplicateSubmit {
    UserRole value();
}
