package de.kiwi.api.util

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import kotlin.reflect.KClass

/**
 * Create a [org.slf4j.Logger] for the given class.
 * Use like `private val log = slf4j(MyService::class)`.
 */
fun slf4j(`class`: KClass<*>): Logger = LoggerFactory.getLogger(`class`.java)!!

/**
 * Create a [org.slf4j.Logger] for the given type.
 * Use like `private val log = slf4j<MyService>()`.
 */
inline fun <reified T> slf4j(): Logger = slf4j(T::class)

/**
 * Create a [org.slf4j.Logger] for the given name.
 * Use like `private val log = slf4j("com.example.MyService")`.
 */
fun slf4j(name: String): Logger = LoggerFactory.getLogger(name)!!
