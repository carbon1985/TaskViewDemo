package com.example.taskviewdemo

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

class RemoteCarTaskView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    interface Listener {
        fun onStatusChanged(message: String)
    }

    var listener: Listener? = null
        set(value) {
            field = value
            value?.onStatusChanged(status)
        }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }
    private var bridge: CarLibTaskViewBridge? = null
    private var remoteTaskView: View? = null
    private var status = "Waiting for RemoteCarTaskView initialization..."

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isInEditMode || bridge != null) return
        post { createRemoteCarTaskView() }
    }

    fun onHostAppeared() {
        bridge?.hostAppeared()
        bridge?.showEmbeddedTask()
    }

    fun onHostDisappeared() {
        bridge?.hostDisappeared()
    }

    fun updateHeight(dp: Int) {
        val targetHeight = (dp * resources.displayMetrics.density).toInt()
        layoutParams = layoutParams.apply { height = targetHeight }
        post {
            remoteTaskView?.requestLayout()
            bridge?.updateWindowBounds()
        }
    }

    fun launchEmbeddedActivity() {
        val currentBridge = bridge ?: run {
            setStatus("RemoteCarTaskView is not ready")
            return
        }
        runCatching {
            currentBridge.showEmbeddedTask()
            currentBridge.startActivityIfSupported()
            setStatus("Requested EmbeddedActivity in RemoteCarTaskView")
        }.onFailure {
            setStatus("Launch failed: ${it.shortMessage()}")
            Log.e(TAG, "Unable to request EmbeddedActivity in RemoteCarTaskView", it)
        }
    }

    fun release() {
        runCatching { bridge?.release() }
        bridge = null
        remoteTaskView = null
        removeAllViews()
    }

    private fun createRemoteCarTaskView() {
        runCatching {
            val createdBridge = CarLibTaskViewBridge(
                hostContext = context,
                mainExecutor = mainExecutor,
                embeddedIntent = Intent(context, EmbeddedActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            )
            bridge = createdBridge
            createdBridge.connect(
                onControllerConnected = {
                    setStatus("CarTaskViewController connected")
                },
                onTaskViewCreated = { taskView ->
                    attachTaskView(taskView)
                    setStatus("RemoteCarTaskView created")
                },
                onTaskViewInitialized = {
                    setStatus("RemoteCarTaskView initialized")
                },
                onTaskAppeared = { taskId, component ->
                    setStatus("Task $taskId appeared: $component")
                    setRemoteBackgroundTransparent()
                },
                onTaskVanished = { taskId ->
                    setStatus("Task $taskId vanished")
                },
                onDisconnected = {
                    setStatus("CarTaskViewController disconnected")
                    removeAllViews()
                    remoteTaskView = null
                }
            )
        }.onFailure {
            setStatus("RemoteCarTaskView unavailable: ${it.shortMessage()}")
            Log.e(TAG, "Unable to create android.car.app.RemoteCarTaskView", it)
        }
    }

    private fun attachTaskView(taskView: View) {
        if (taskView.parent === this) return
        (taskView.parent as? ViewGroup)?.removeView(taskView)
        removeAllViews()
        remoteTaskView = taskView
        addView(taskView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        post {
            bridge?.hostAppeared()
            bridge?.updateWindowBounds()
        }
    }

    private fun setRemoteBackgroundTransparent() {
        remoteTaskView?.setBackgroundColor(Color.TRANSPARENT)
    }

    private fun setStatus(message: String) {
        status = message
        listener?.onStatusChanged(message)
    }

    private fun Throwable.shortMessage(): String {
        return "${javaClass.simpleName}: ${message ?: cause?.message ?: "no detail"}"
    }

    private class CarLibTaskViewBridge(
        hostContext: Context,
        private val mainExecutor: Executor,
        private val embeddedIntent: Intent
    ) {
        private val carClass = Class.forName("android.car.Car")
        private val carActivityManagerClass = Class.forName("android.car.app.CarActivityManager")
        private val controllerCallbackClass =
            Class.forName("android.car.app.CarTaskViewControllerCallback")
        private val controlledCallbackClass =
            Class.forName("android.car.app.ControlledRemoteCarTaskViewCallback")
        private val configBuilderClass =
            Class.forName("android.car.app.ControlledRemoteCarTaskViewConfig\$Builder")
        private val hostLifecycleClass =
            Class.forName("android.car.app.CarTaskViewControllerHostLifecycle")
        private val windowContext = hostContext.createWindowContext(
            WindowManager.LayoutParams.TYPE_APPLICATION_STARTING,
            null
        )
        private val car = carClass.callStatic("createCar", arrayOf(Context::class.java), windowContext)
        private val carActivityManager =
            car.callAny("getCarManager", arrayOf(Class::class.java), carActivityManagerClass)
        private val hostLifecycle = hostLifecycleClass.newInstanceCompat()
        private var controller: Any? = null
        private var taskView: Any? = null

        fun connect(
            onControllerConnected: () -> Unit,
            onTaskViewCreated: (View) -> Unit,
            onTaskViewInitialized: () -> Unit,
            onTaskAppeared: (Int, String) -> Unit,
            onTaskVanished: (Int) -> Unit,
            onDisconnected: () -> Unit
        ) {
            val controlledCallback = Proxy.newProxyInstance(
                controlledCallbackClass.classLoader,
                arrayOf(controlledCallbackClass),
                ControlledTaskViewCallbackHandler(
                    onTaskViewCreated = {
                        taskView = it
                        onTaskViewCreated(it as View)
                    },
                    onTaskViewInitialized = onTaskViewInitialized,
                    onTaskAppeared = onTaskAppeared,
                    onTaskVanished = onTaskVanished
                )
            )
            val controllerCallback = Proxy.newProxyInstance(
                controllerCallbackClass.classLoader,
                arrayOf(controllerCallbackClass),
                InvocationHandler { _, method, args ->
                    when (method.name) {
                        "onConnected" -> {
                            controller = args?.firstOrNull()
                            onControllerConnected()
                            createControlledRemoteCarTaskView(controlledCallback)
                        }
                        "onDisconnected" -> {
                            controller = null
                            taskView = null
                            onDisconnected()
                        }
                    }
                    method.defaultValue()
                }
            )

            carActivityManager.callAny(
                "getCarTaskViewController",
                arrayOf(Context::class.java, hostLifecycleClass, Executor::class.java, controllerCallbackClass),
                windowContext,
                hostLifecycle,
                mainExecutor,
                controllerCallback
            )
        }

        fun hostAppeared() {
            hostLifecycle.callAny("hostAppeared")
        }

        fun hostDisappeared() {
            hostLifecycle.callAny("hostDisappeared")
        }

        fun updateWindowBounds() {
            taskView?.callAny("updateWindowBounds")
        }

        fun showEmbeddedTask() {
            taskView?.callAny("showEmbeddedTask")
        }

        fun startActivityIfSupported() {
            taskView?.callAny("startActivity")
        }

        fun release() {
            taskView?.callAny("release")
            controller?.callAny("release")
            hostLifecycle.callAny("hostDestroyed")
            car.callAny("disconnect")
        }

        private fun createControlledRemoteCarTaskView(controlledCallback: Any) {
            val config = configBuilderClass.newInstanceCompat()
                .callAny("setActivityIntent", arrayOf(Intent::class.java), embeddedIntent)!!
                .callAny("setShouldAutoRestartOnTaskRemoval", arrayOf(Boolean::class.javaPrimitiveType!!), false)!!
                .callAny("build")!!

            controller.callAny(
                "createControlledRemoteCarTaskView",
                arrayOf(config.javaClass, Executor::class.java, controlledCallbackClass),
                config,
                mainExecutor,
                controlledCallback
            )
        }

        private class ControlledTaskViewCallbackHandler(
            private val onTaskViewCreated: (Any) -> Unit,
            private val onTaskViewInitialized: () -> Unit,
            private val onTaskAppeared: (Int, String) -> Unit,
            private val onTaskVanished: (Int) -> Unit
        ) : InvocationHandler {
            override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
                when (method.name) {
                    "onTaskViewCreated" -> args?.firstOrNull()?.let(onTaskViewCreated)
                    "onTaskViewInitialized" -> onTaskViewInitialized()
                    "onTaskViewReleased" -> Unit
                    "onTaskAppeared" -> {
                        val taskInfo = args?.firstOrNull()
                        onTaskAppeared(taskInfo.taskId(), taskInfo.baseActivity())
                    }
                    "onTaskInfoChanged" -> Unit
                    "onTaskVanished" -> onTaskVanished(args?.firstOrNull().taskId())
                }
                return method.defaultValue()
            }
        }

        private companion object {
            fun Class<*>.newInstanceCompat(): Any {
                val constructor = getDeclaredConstructor()
                constructor.isAccessible = true
                return constructor.newInstance()
            }

            fun Class<*>.callStatic(
                name: String,
                parameterTypes: Array<Class<*>> = emptyArray(),
                vararg args: Any?
            ): Any {
                val method = getDeclaredMethod(name, *parameterTypes)
                method.isAccessible = true
                return method.invoke(null, *args)
                    ?: error("$name returned null")
            }

            fun Any?.callAny(
                name: String,
                parameterTypes: Array<Class<*>> = emptyArray(),
                vararg args: Any?
            ): Any? {
                val receiver = this ?: error("Cannot call $name on null")
                val method = receiver.javaClass.findMethod(name, parameterTypes)
                method.isAccessible = true
                return method.invoke(receiver, *args)
            }

            fun Class<*>.findMethod(name: String, parameterTypes: Array<Class<*>>): Method {
                var current: Class<*>? = this
                while (current != null) {
                    runCatching {
                        return current.getDeclaredMethod(name, *parameterTypes)
                    }
                    current = current.superclass
                }
                return getMethod(name, *parameterTypes)
            }

            fun Method.defaultValue(): Any? {
                return when (returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Byte.TYPE -> 0.toByte()
                    java.lang.Short.TYPE -> 0.toShort()
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    java.lang.Character.TYPE -> 0.toChar()
                    else -> null
                }
            }

            fun Any?.taskId(): Int {
                return readField("taskId") as? Int ?: -1
            }

            fun Any?.baseActivity(): String {
                return readField("baseActivity")?.toString() ?: "unknown"
            }

            fun Any?.readField(name: String): Any? {
                val receiver = this ?: return null
                var current: Class<*>? = receiver.javaClass
                while (current != null) {
                    runCatching {
                        val field = current.getDeclaredField(name)
                        field.isAccessible = true
                        return field.get(receiver)
                    }
                    current = current.superclass
                }
                return null
            }
        }
    }

    private companion object {
        const val TAG = "RemoteCarTaskViewDemo"
    }
}
