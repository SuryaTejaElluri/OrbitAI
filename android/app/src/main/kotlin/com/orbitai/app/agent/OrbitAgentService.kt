package com.orbitai.app.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.delay

/**
 * "OrbitAI app actions": an accessibility service the user turns on in Android settings. It only
 * acts while carrying out something the user asked for (a quick skill or a phone-agent task); it
 * never watches or records the screen otherwise. While it works, a Stop button floats on screen.
 */
class OrbitAgentService : AccessibilityService() {
  @Volatile private var lastEventAt = 0L
  private var overlay: LinearLayout? = null
  private var overlayText: TextView? = null

  override fun onServiceConnected() {
    super.onServiceConnected()
    instance = this
  }

  override fun onDestroy() {
    hideOverlay()
    if (instance === this) instance = null
    super.onDestroy()
  }

  override fun onUnbind(intent: android.content.Intent?): Boolean {
    if (instance === this) instance = null
    return super.onUnbind(intent)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    lastEventAt = System.currentTimeMillis()
  }

  override fun onInterrupt() {}

  // ---- reading the screen -----------------------------------------------------------------------

  fun currentPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

  fun snapshot(): Snapshot<NodeAdapter> {
    val root = rootInActiveWindow
    return ScreenSerializer.flatten(root?.packageName?.toString().orEmpty(), root?.let { NodeAdapter(it) })
  }

  /** Wait until the screen stops changing (or [maxMs] passes). */
  suspend fun settle(quietMs: Long = 600, maxMs: Long = 4000) {
    val start = System.currentTimeMillis()
    delay(250)
    while (System.currentTimeMillis() - lastEventAt < quietMs && System.currentTimeMillis() - start < maxMs) delay(100)
  }

  /** Wait for a node matching [predicate] in an app ([packagePrefix]); null on timeout. */
  suspend fun waitFor(packagePrefix: String, timeoutMs: Long = 8000, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
      val root = rootInActiveWindow
      if (root != null && root.packageName?.toString().orEmpty().startsWith(packagePrefix)) {
        find(root, predicate)?.let { return it }
      }
      delay(250)
    }
    return null
  }

  fun find(root: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
    if (predicate(root)) return root
    for (i in 0 until root.childCount) {
      val child = root.getChild(i) ?: continue
      find(child, predicate)?.let { return it }
    }
    return null
  }

  fun screenTexts(): List<String> {
    val out = mutableListOf<String>()
    fun walk(node: AccessibilityNodeInfo?) {
      node ?: return
      node.text?.toString()?.let(out::add)
      node.contentDescription?.toString()?.let(out::add)
      for (i in 0 until node.childCount) walk(node.getChild(i))
    }
    walk(rootInActiveWindow)
    return out
  }

  // ---- acting -------------------------------------------------------------------------------------

  /** Click the node, or its nearest clickable parent; falls back to a tap gesture on its centre. */
  fun tap(node: AccessibilityNodeInfo): Boolean {
    var current: AccessibilityNodeInfo? = node
    while (current != null) {
      if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
      current = current.parent
    }
    val bounds = Rect().also(node::getBoundsInScreen)
    if (bounds.isEmpty) return false
    val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
    return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
  }

  fun type(node: AccessibilityNodeInfo, text: String): Boolean {
    if (node.isPassword) return false // never typed by OrbitAI
    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  fun scroll(node: AccessibilityNodeInfo, down: Boolean): Boolean =
    node.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

  fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

  // ---- the floating "OrbitAI is working · Stop" bar -----------------------------------------------

  fun showOverlay(text: String, onStop: () -> Unit) {
    if (overlay != null) {
      overlayText?.text = text
      return
    }
    val wm = getSystemService(WindowManager::class.java)
    val density = resources.displayMetrics.density
    val label = TextView(this).apply {
      this.text = text
      setTextColor(Color.WHITE)
      textSize = 14f
      maxLines = 2
      layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val stop = Button(this).apply {
      this.text = "Stop"
      setOnClickListener { onStop() }
    }
    val bar = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      val pad = (12 * density).toInt()
      setPadding(pad * 2, pad, pad, pad)
      background = GradientDrawable().apply {
        cornerRadius = 28 * density
        setColor(Color.parseColor("#E6201A3D"))
        setStroke((1 * density).toInt(), Color.parseColor("#8B7CF8"))
      }
      addView(label)
      addView(stop)
    }
    val params =
      WindowManager.LayoutParams(
          WindowManager.LayoutParams.MATCH_PARENT,
          WindowManager.LayoutParams.WRAP_CONTENT,
          WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
          WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
          PixelFormat.TRANSLUCENT,
        )
        .apply {
          gravity = Gravity.TOP
          y = (36 * density).toInt()
          horizontalMargin = 0.03f
        }
    runCatching { wm.addView(bar, params) }.onSuccess {
      overlay = bar
      overlayText = label
    }
  }

  fun hideOverlay() {
    overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
    overlay = null
    overlayText = null
  }

  companion object {
    @Volatile var instance: OrbitAgentService? = null
      private set

    /** Turned on in Android settings (Accessibility > OrbitAI app actions)? */
    fun isEnabled(context: Context): Boolean {
      val me = ComponentName(context, OrbitAgentService::class.java).flattenToString()
      val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
      return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }
  }
}

/** Adapts Android's node to the pure [UiNode] used by [ScreenSerializer]. */
class NodeAdapter(val node: AccessibilityNodeInfo) : UiNode {
  override val className get() = node.className?.toString()
  override val text get() = node.text?.toString()
  override val contentDescription get() = node.contentDescription?.toString()
  override val viewId: String? get() = node.viewIdResourceName
  override val clickable get() = node.isClickable || node.isLongClickable
  override val editable get() = node.isEditable
  override val scrollable get() = node.isScrollable
  override val checkable get() = node.isCheckable
  override val checked get() = node.isChecked
  override val password get() = node.isPassword
  override val visible get() = node.isVisibleToUser
  override val children: List<UiNode>
    get() = (0 until node.childCount).mapNotNull { node.getChild(it)?.let(::NodeAdapter) }
}
