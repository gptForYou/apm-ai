package com.apm.agent.plugin.oracle;

import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.ClassFileVersion;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.pool.TypePool;
import net.bytebuddy.utility.OpenedClassReader;

/**
 * 将生成的类文件版本提升到 Java 5 (major=49)。
 * <p>
 * ojdbc14 等老驱动由 Java 1.2 编译(类文件 major=46),ByteBuddy 内联 Advice 时需要把
 * 类字面量 / 类型写入常量池,而这在类文件版本 46(Java 2)下不被 JVM 规范允许,会抛
 * "Cannot write type to constant pool for class file version Java 2 (46)"。
 * 提升到 49(Java 5)的选点理由：
 * <ul>
 *   <li>&ge;49 才允许在常量池写类字面量(ldc 一个 Class 类型),满足 Advice 内联需求;</li>
 *   <li>&lt;50 的类不强制要求 StackMapTable,因此未织入的原始方法(Java 1.2 编译、无
 *       stackmap frame)不会被 JVM 以 VerifyError 拒绝——直接升到 52(Java 8)就会踩坑。</li>
 * </ul>
 * 该 wrapper 处于事件流最外层,在把类版本命令传递给下游(ValidatingClassVisitor /
 * ClassWriter)之前改写版本,既通过 ByteBuddy 的版本校验,也写出合法字节码。
 */
public class ClassFileVersionBump extends AsmVisitorWrapper.AbstractBase {

    private final ClassFileVersion version = ClassFileVersion.JAVA_V5;

    @Override
    public ClassVisitor wrap(TypeDescription instrumentedType, ClassVisitor classVisitor,
            Implementation.Context implementationContext, TypePool typePool,
            FieldList<FieldDescription.InDefinedShape> fieldList, MethodList<?> methodList,
            int writerFlags, int readerFlags) {
        return new ClassVisitor(OpenedClassReader.ASM_API, classVisitor) {
            @Override
            public void visit(int version, int access, String name, String signature,
                    String superName, String[] interfaces) {
                super.visit(ClassFileVersionBump.this.version.getMajorVersion(), access,
                        name, signature, superName, interfaces);
            }
        };
    }

    @Override
    public String toString() {
        return "ClassFileVersionBump(" + version + ")";
    }
}