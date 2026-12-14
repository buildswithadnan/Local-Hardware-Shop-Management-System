package com.thsms.desktop

import com.thsms.shared.domain.gateway.NetworkMonitor
import java.net.NetworkInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class WindowsNetworkMonitor : NetworkMonitor {
  private val _isOnline = MutableStateFlow(readOnlineStatus())
  override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

  override fun checkIsOnlineNow(): Boolean {
    val online = readOnlineStatus()
    _isOnline.value = online
    return online
  }

  private fun readOnlineStatus(): Boolean {
    return runCatching {
      val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching true
      var foundUp = false
      while (interfaces.hasMoreElements()) {
        val iface = interfaces.nextElement()
        if (iface.isUp && !iface.isLoopback) {
          foundUp = true
          break
        }
      }
      foundUp
    }.getOrDefault(true)
  }
}
