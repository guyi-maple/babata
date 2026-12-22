package cc.guyimaple.project.babata.common.domain.id;

import org.hibernate.annotations.IdGeneratorType;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/** 将实体主键字段绑定到 Yitter 标识生成器。 */
@IdGeneratorType(YitterIdGenerator.class)
@Retention(RUNTIME)
@Target({FIELD, METHOD})
public @interface YitterId {
}
