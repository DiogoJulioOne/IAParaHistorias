package br.com.iaparahistorias

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.util.UUID

fun Context.appSettings(): SharedPreferences = getSharedPreferences("configuracao", Context.MODE_PRIVATE)

fun Context.newPrivateFile(): File = File(filesDir, UUID.randomUUID().toString())

fun Context.updateCache(): File = File(cacheDir, "updates")

fun Context.updateCredentials(): ApiKeyStore = ApiKeyStore(this, "github_updates_v1")
