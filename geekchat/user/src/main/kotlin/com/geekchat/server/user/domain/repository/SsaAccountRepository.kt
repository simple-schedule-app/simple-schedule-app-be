package com.geekchat.server.user.domain.repository

/** SSA's accounts, as far as chat has to know them. They belong to SSA: chat only reads. */
interface SsaAccountRepository {

    /** Whether an SSA account other than [accountId] logs in as [username]. A null [accountId] has no account: any counts. */
    fun isLoginIdOfAnotherAccount(username: String, accountId: Long?): Boolean
}
