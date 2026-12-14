package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.thsms.shared.domain.gateway.NetworkMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidNetworkMonitor(
  context: Context,
) : NetworkMonitor {
  private val connectivityManager =
    context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

  private val _isOnline = MutableStateFlow(readOnlineStatus())
  override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

  private val callback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
      _isOnline.value = true
    }

    override fun onLost(network: Network) {
      _isOnline.value = readOnlineStatus()
    }

    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
      val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
      _isOnline.value = hasInternet
    }
  }

  init {
    runCatching {
      connectivityManager?.registerDefaultNetworkCallback(callback)
    }
  }

  override fun checkIsOnlineNow(): Boolean {
    val online = readOnlineStatus()
    _isOnline.value = online
    return online
  }

  private fun readOnlineStatus(): Boolean {
    val cm = connectivityManager ?: return true
    return runCatching {
      val network = cm.activeNetwork ?: return@runCatching false
      val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
      caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)
  }
}
