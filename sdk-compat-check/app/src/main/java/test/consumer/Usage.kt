package test.consumer

import dev.peekr.PeekrFlags
import dev.peekr.PeekrInterceptor
import okhttp3.OkHttpClient

// The two things a Peekr user's code touches.
fun client(): OkHttpClient = OkHttpClient.Builder().addInterceptor(PeekrInterceptor()).build()
fun newCheckout(): Boolean = PeekrFlags.boolean("new_checkout", default = false)
