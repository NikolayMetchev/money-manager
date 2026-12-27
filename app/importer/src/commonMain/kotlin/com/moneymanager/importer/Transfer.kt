package com.moneymanager.importer

import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.recognise
import kotlinx.datetime.plus

fun recognise(file: FileBatch): List<Record> = recognise(file.batch)
