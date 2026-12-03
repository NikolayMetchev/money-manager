package com.moneymanager.coroutines

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Suppress("InjectDispatcher") // Platform binding for the I/O dispatcher.
actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
