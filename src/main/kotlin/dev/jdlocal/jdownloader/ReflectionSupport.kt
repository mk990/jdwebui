package dev.jdlocal.jdownloader

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal object ReflectionSupport {
    fun construct(className: String): Any = Class.forName(className).getDeclaredConstructor().apply { isAccessible = true }.newInstance()

    fun call(target: Any, name: String, vararg args: Any?): Any? {
        val method = target.javaClass.methods.firstOrNull { candidate ->
            candidate.name == name && candidate.parameterCount == args.size && candidate.parameterTypes.zip(args).all { (type, arg) -> compatible(type, arg) }
        } ?: throw NoSuchMethodException("${target.javaClass.name}.$name(${args.joinToString { it?.javaClass?.simpleName ?: "null" }})")
        return invoke(method, target, args)
    }

    fun callStatic(className: String, name: String, vararg args: Any?): Any? {
        val type = Class.forName(className)
        val method = type.methods.firstOrNull { candidate ->
            candidate.name == name && candidate.parameterCount == args.size && candidate.parameterTypes.zip(args).all { (parameter, arg) -> compatible(parameter, arg) }
        } ?: throw NoSuchMethodException("$className.$name")
        return invoke(method, null, args)
    }

    fun set(target: Any, property: String, value: Any?) {
        val setter = "set" + property.replaceFirstChar(Char::uppercase)
        call(target, setter, value)
    }

    fun get(target: Any, property: String, default: Any? = null): Any? {
        val suffix = property.replaceFirstChar(Char::uppercase)
        val method = target.javaClass.methods.firstOrNull { it.parameterCount == 0 && (it.name == "get$suffix" || it.name == "is$suffix") }
            ?: return default
        return runCatching { invoke(method, target, emptyArray()) }.getOrDefault(default)
    }

    private fun invoke(method: Method, target: Any?, args: Array<out Any?>): Any? = try {
        method.invoke(target, *args)
    } catch (error: InvocationTargetException) {
        throw error.targetException
    }

    private fun compatible(parameter: Class<*>, argument: Any?): Boolean {
        if (argument == null) return !parameter.isPrimitive
        if (parameter.isAssignableFrom(argument.javaClass)) return true
        return when (parameter) {
            java.lang.Boolean.TYPE -> argument is Boolean
            java.lang.Integer.TYPE -> argument is Int
            java.lang.Long.TYPE -> argument is Long
            java.lang.Double.TYPE -> argument is Double
            java.lang.Float.TYPE -> argument is Float
            java.lang.Short.TYPE -> argument is Short
            java.lang.Byte.TYPE -> argument is Byte
            java.lang.Character.TYPE -> argument is Char
            else -> false
        }
    }
}

