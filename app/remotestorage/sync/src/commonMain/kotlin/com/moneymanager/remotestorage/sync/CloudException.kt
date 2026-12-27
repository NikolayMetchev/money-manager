package com.moneymanager.remotestorage.sync

/** What the cloud copy of a database can't be used for as things are. The message is for a person. */
sealed class CloudException(
    message: String,
) : IllegalStateException(message)

/** The password of the copy in the cloud has to be given with [CloudDatabases.unlock] first. */
class CloudPasswordNeeded(
    val location: String,
) : CloudException("The password of the copy in the cloud is needed.")

class CloudNameTaken(
    val copies: List<CloudCopy>,
) : CloudException("There is already a database of this name in the cloud.")

class NoCloudCopy : CloudException("There is no copy of this database in the cloud.")

/** A person has to say which of [copies] to take. */
class SeveralCloudCopies(
    val copies: List<CloudCopy>,
) : CloudException("Two devices uploaded without seeing each other, and one copy has to be chosen.")

class ChangesNotInCloud : CloudException("This device has changes that are not in the cloud, and downloading would lose them.")
