package com.nagpur.batterylabelpro

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.util.UUID

class MainActivity : Activity() {
    private val sppUuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var printerSocket: BluetoothSocket? = null
    private lateinit var status: TextView
    private lateinit var scanInput: EditText
    private lateinit var batteryType: EditText
    private lateinit var serial: EditText
    private lateinit var brand: EditText
    private lateinit var mfgDate: EditText
    private lateinit var history: TextView
    private var lastPrinted = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 24)
        }
        root.addView(TextView(this).apply {
            text = "BATTERY LABEL PRO"
            textSize = 23f
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Scan battery QR → verify → print"
            textSize = 14f
        })
        status = TextView(this).apply { text = "Printer not connected"; textSize = 14f }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "CONNECT BLUETOOTH PRINTER"
            setOnClickListener { choosePrinter() }
        })
        root.addView(section("1. SCAN QR CODE"))
        scanInput = EditText(this).apply {
            hint = "Scan here (scanner should send Enter)"
            minLines = 2
            gravity = Gravity.TOP
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(false)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) { parseScan(); true } else false
            }
        }
        root.addView(scanInput)
        root.addView(Button(this).apply { text = "PROCESS SCAN"; setOnClickListener { parseScan() } })
        root.addView(section("2. LABEL INFORMATION"))
        batteryType = addField(root, "Battery type / model")
        serial = addField(root, "Serial number")
        brand = addField(root, "Brand (optional)")
        mfgDate = addField(root, "Manufacturing date (optional)")
        root.addView(Button(this).apply {
            text = "PRINT 30 × 15 MM LABEL"
            setOnClickListener { printLabel() }
        })
        root.addView(section("3. RECENT PRINTS"))
        history = TextView(this).apply { text = "No labels printed in this session." }
        root.addView(history)
        root.addView(TextView(this).apply {
            text = "Compatibility: Bluetooth Classic SPP + TSPL printers only."
            textSize = 12f
        })
        setContentView(ScrollView(this).apply { addView(root) })
        requestBluetoothPermission()
    }

    private fun section(label: String) = TextView(this).apply {
        text = label
        textSize = 14f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, 20, 0, 8)
    }

    private fun addField(root: LinearLayout, hintText: String): EditText {
        val field = EditText(this).apply { hint = hintText; textSize = 16f; setSingleLine(true) }
        root.addView(field)
        return field
    }

    private fun requestBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 44)
        }
    }

    private fun parseScan() {
        val raw = scanInput.text.toString().trim()
        if (raw.isEmpty()) { toast("Scan data is empty"); return }
        val values = linkedMapOf<String, String>()
        try {
            if (raw.startsWith("{")) {
                val json = org.json.JSONObject(raw)
                val keys = json.keys()
                while (keys.hasNext()) { val key = keys.next(); values[key.lowercase()] = json.optString(key, "") }
            }
        } catch (_: Exception) { }
        if (values.isEmpty()) raw.split(Regex("[\n\r|;,]+")).forEach { part ->
            val pair = part.split(Regex("[:=]"), limit = 2)
            if (pair.size == 2) values[pair[0].trim().lowercase()] = pair[1].trim()
        }
        fun find(vararg keys: String): String = keys.firstNotNullOfOrNull { wanted ->
            values.entries.firstOrNull { it.key.contains(wanted) }?.value?.takeIf { it.isNotBlank() }
        } ?: ""
        val type = find("model", "battery_type", "type", "product", "sku")
        val sn = find("serial", "sno", "s_no", "sn")
        if (type.isNotBlank()) batteryType.setText(type)
        if (sn.isNotBlank()) serial.setText(sn)
        find("brand", "make", "manufacturer").takeIf { it.isNotBlank() }?.let { brand.setText(it) }
        find("mfg", "manufactur", "date").takeIf { it.isNotBlank() }?.let { mfgDate.setText(it) }
        toast(if (type.isNotBlank() || sn.isNotBlank()) "Battery information extracted" else "QR received; enter type and serial manually")
    }

    private fun choosePrinter() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestBluetoothPermission(); toast("Allow Bluetooth permission, then tap Connect"); return
        }
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) { toast("Turn on Bluetooth first"); return }
        try {
            val devices = adapter.bondedDevices.toList()
            if (devices.isEmpty()) { toast("Pair printer in Android Bluetooth settings first"); return }
            AlertDialog.Builder(this).setTitle("Choose paired printer")
                .setItems(devices.map { "${it.name ?: "Bluetooth device"} (${it.address})" }.toTypedArray()) { _, index ->
                    connectPrinter(devices[index])
                }.setNegativeButton("Cancel", null).show()
        } catch (_: SecurityException) { toast("Bluetooth permission required") }
    }

    private fun connectPrinter(device: BluetoothDevice) {
        status.text = "Connecting to printer…"
        Thread {
            try {
                val candidate = device.createRfcommSocketToServiceRecord(sppUuid)
                candidate.connect()
                printerSocket?.close()
                printerSocket = candidate
                runOnUiThread { status.text = "Connected: ${device.name ?: device.address}"; toast("Printer connected") }
            } catch (_: Exception) {
                runOnUiThread { status.text = "Printer not connected"; toast("Could not connect: printer may use BLE or another protocol") }
            }
        }.start()
    }

    private fun printLabel() {
        val type = batteryType.text.toString().trim()
        val sn = serial.text.toString().trim()
        if (type.isEmpty() || sn.isEmpty()) { toast("Battery type and serial number are required"); return }
        if (sn == lastPrinted) {
            AlertDialog.Builder(this).setTitle("Possible duplicate")
                .setMessage("This serial was just printed. Print it again?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Print again") { _, _ -> sendLabel(type, sn) }.show()
        } else sendLabel(type, sn)
    }

    private fun sendLabel(type: String, sn: String) {
        val output = try { printerSocket?.outputStream } catch (_: Exception) { null }
        if (output == null) { toast("Connect a compatible printer first"); return }
        fun safe(value: String) = value.replace("\"", "'").replace("\n", " ").replace("\r", " ")
        val commands = buildString {
            append("SIZE 30 mm,15 mm\r\nGAP 2 mm,0 mm\r\nDIRECTION 1\r\nCLS\r\n")
            if (brand.text.isNotBlank()) append("TEXT 12,8,\"0\",0,1,1,\"${safe(brand.text.toString())}\"\r\n")
            append("TEXT 12,35,\"0\",0,1,1,\"${safe(type)}\"\r\n")
            append("TEXT 12,65,\"0\",0,1,1,\"SN: ${safe(sn)}\"\r\n")
            if (mfgDate.text.isNotBlank()) append("TEXT 12,95,\"0\",0,1,1,\"MFG: ${safe(mfgDate.text.toString())}\"\r\n")
            append("PRINT 1,1\r\n")
        }
        Thread {
            try {
                output.write(commands.toByteArray(Charsets.US_ASCII)); output.flush(); lastPrinted = sn
                runOnUiThread { history.text = "✓ $type | $sn\n" + history.text; toast("Print command sent") }
            } catch (_: Exception) { runOnUiThread { toast("Printing failed; check printer protocol and connection") } }
        }.start()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        try { printerSocket?.close() } catch (_: Exception) { }
        super.onDestroy()
    }
}
