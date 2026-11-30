package com.carlos.controltele

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.InetAddress

internal class AndroidTvDiscovery(context: Context) {
    private val manager = context.applicationContext.getSystemService(NsdManager::class.java)
    private val devices = linkedMapOf<String, TvDevice>()
    private var onDevicesChanged: ((List<TvDevice>) -> Unit)? = null
    private var onDiscoveryError: ((String) -> Unit)? = null
    private var isDiscovering = false
    private var isStopping = false
    private var discoveryRequested = false
    private val resolvingServices = mutableSetOf<String>()

    private val resolveListener = object : NsdManager.ResolveListener {
        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            synchronized(devices) {
                resolvingServices.remove(serviceInfo.serviceName)
            }
        }

        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            synchronized(devices) {
                resolvingServices.remove(serviceInfo.serviceName)
            }
            val host: InetAddress = serviceInfo.host ?: return
            val hostAddress = host.hostAddress ?: return
            synchronized(devices) {
                if (!discoveryRequested) return
                devices[hostAddress] = TvDevice(
                    name = serviceInfo.serviceName.replace('_', ' ').trim().ifBlank { "Android TV" },
                    host = hostAddress,
                    serviceName = serviceInfo.serviceName,
                )
                publishDevices()
            }
        }
    }

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            isDiscovering = true
            isStopping = false
            synchronized(devices) {
                devices.clear()
                resolvingServices.clear()
                publishDevices()
            }
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (serviceInfo.serviceType.startsWith(SERVICE_TYPE) && discoveryRequested) {
                synchronized(devices) {
                    if (!resolvingServices.add(serviceInfo.serviceName)) return
                }
                try {
                    manager.resolveService(serviceInfo, resolveListener)
                } catch (_: IllegalArgumentException) {
                    // The service may have disappeared while discovery was resolving it.
                    synchronized(devices) {
                        resolvingServices.remove(serviceInfo.serviceName)
                    }
                }
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            synchronized(devices) {
                devices.entries.removeAll { it.value.serviceName == serviceInfo.serviceName }
                resolvingServices.remove(serviceInfo.serviceName)
                publishDevices()
            }
        }

        override fun onDiscoveryStopped(serviceType: String) {
            isDiscovering = false
            isStopping = false
            if (discoveryRequested) startDiscovery()
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            isDiscovering = false
            isStopping = false
            onDiscoveryError?.invoke("No se pudo buscar televisores en la red (código $errorCode).")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            isStopping = false
            onDiscoveryError?.invoke("No se pudo detener la búsqueda de televisores (código $errorCode).")
        }
    }

    fun start(onChanged: (List<TvDevice>) -> Unit, onError: (String) -> Unit) {
        onDevicesChanged = onChanged
        onDiscoveryError = onError
        discoveryRequested = true
        if (!isDiscovering && !isStopping) startDiscovery()
    }

    fun refresh() {
        synchronized(devices) {
            devices.clear()
            resolvingServices.clear()
            publishDevices()
        }
        if (isDiscovering && !isStopping) {
            isStopping = true
            stopDiscovery()
        } else if (!isStopping) {
            startDiscovery()
        }
    }

    private fun startDiscovery() {
        if (!discoveryRequested || isDiscovering || isStopping) return
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (_: IllegalArgumentException) {
            onDiscoveryError?.invoke("No se pudo iniciar la búsqueda de televisores.")
        }
    }

    fun stop() {
        if (isDiscovering) {
            isStopping = true
            stopDiscovery()
        }
        discoveryRequested = false
        onDevicesChanged = null
        onDiscoveryError = null
    }

    private fun stopDiscovery() {
        try {
            manager.stopServiceDiscovery(discoveryListener)
        } catch (_: IllegalArgumentException) {
            isDiscovering = false
            isStopping = false
        }
    }

    private fun publishDevices() {
        onDevicesChanged?.invoke(devices.values.sortedBy { it.name.lowercase() })
    }

    private companion object {
        const val SERVICE_TYPE = "_androidtvremote2._tcp."
    }
}
