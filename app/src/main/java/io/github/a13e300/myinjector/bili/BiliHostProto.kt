package io.github.a13e300.myinjector.bili

import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/** 宿主 protobuf 的 setter 为私有方法，统一按实际参数类型调用。 */
internal class BiliHostProto(val loader: ClassLoader) {
    private data class Key(val type: Class<*>, val name: String, val count: Int)
    private val methods = ConcurrentHashMap<Key, Method>()

    fun type(name: String): Class<*> = loader.loadClass("com.bapis.bilibili.$name")
    fun make(type: Class<*>): Any = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
    fun make(name: String): Any = make(type(name))
    fun method(type: Class<*>, name: String, count: Int): Method = methods.getOrPut(Key(type, name, count)) {
        (type.declaredMethods + type.methods).distinct().single { it.name == name && it.parameterCount == count }
            .apply { isAccessible = true }
    }
    fun call(value: Any, name: String, vararg args: Any?): Any? =
        method(value.javaClass, name, args.size).invoke(value, *args)
    fun get(value: Any, name: String): Any = call(value, name)!!
    fun number(value: Any, name: String): Long = (get(value, name) as Number).toLong()
    fun list(value: Any, name: String): List<*> = get(value, name) as List<*>
    fun set(value: Any, name: String, arg: Any?) {
        val method = method(value.javaClass, name, 1)
        val converted = if (arg is Number) when (method.parameterTypes[0]) {
            Int::class.javaPrimitiveType -> arg.toInt()
            Long::class.javaPrimitiveType -> arg.toLong()
            Float::class.javaPrimitiveType -> arg.toFloat()
            else -> arg
        } else arg
        method.invoke(value, converted)
    }
    fun copy(value: Any): Any = value.javaClass.getDeclaredMethod("parseFrom", ByteArray::class.java)
        .apply { isAccessible = true }.invoke(null, get(value, "toByteArray"))!!

    fun copyKotlin(value: Any, replacement: Any): Any {
        val copy = value.javaClass.declaredMethods.single {
            it.name == "copy\$default" && Modifier.isStatic(it.modifiers)
        }.apply { isAccessible = true }
        val index = copy.parameterTypes.indexOf(replacement.javaClass)
        val count = copy.parameterCount - 3
        check(index > 0 && count < 32 && copy.parameterTypes[copy.parameterCount - 2] == Int::class.javaPrimitiveType)
        val args = arrayOfNulls<Any>(copy.parameterCount)
        args[0] = value
        args[index] = replacement
        args[args.lastIndex - 1] = ((1 shl count) - 1) and (1 shl (index - 1)).inv()
        return copy.invoke(null, *args)!!
    }
}
