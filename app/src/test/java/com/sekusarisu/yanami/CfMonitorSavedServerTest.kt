package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.local.dao.ServerInstanceDao
import com.sekusarisu.yanami.data.local.entity.ServerInstanceEntity
import com.sekusarisu.yanami.data.remote.PublicMonitorApi
import com.sekusarisu.yanami.data.repository.ServerRepositoryImpl
import com.sekusarisu.yanami.domain.model.ServerInstance
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CfMonitorSavedServerTest {
    @Test
    fun savedPublicServerReopensItsListAndHistory() = runBlocking {
        val dao = TestDao()
        val repository = ServerRepositoryImpl(dao)

        val saved = ServerInstance(name = "CF panel", baseUrl = "https://example.com/panel/")
        val id = repository.add(saved)
        repository.setActive(id)

        val reopened = requireNotNull(repository.getSelected())
        assertEquals(id, reopened.id)
        assertEquals("CF panel", reopened.name)
        assertEquals(reopened, repository.getById(id))

        val calls = mutableListOf<String>()
        val api = PublicMonitorApi(get = { url ->
            calls += url.encodedPath
            when (url.encodedPath) {
                "/panel/api/config" -> "{}"
                "/panel/api/servers" -> """{"servers":[{"id":"node & 1","name":"First"}]}"""
                "/panel/api/history/all" -> {
                    assertEquals("node & 1", url.queryParameter("id"))
                    """[{"timestamp":1700000000000,"cpu":5}]"""
                }
                else -> error("Unexpected public path: ${url.encodedPath}")
            }
        })
        val base = requireNotNull(PublicMonitorApi.parseBase(reopened.baseUrl))
        val node = api.nodes(base).single()
        assertEquals("First", node.name)
        assertEquals(5.0, api.history(base, node.id).single().metrics.cpu!!, 0.0)
        assertEquals(listOf("/panel/api/config", "/panel/api/servers", "/panel/api/config", "/panel/api/history/all"), calls)
    }

    @Test
    fun removingServerClearsActiveSelection() = runBlocking {
        val dao = TestDao()
        val repository = ServerRepositoryImpl(dao)
        val id = repository.add(ServerInstance(name = "Old", baseUrl = "https://example.com/"))
        repository.setActive(id)
        assertEquals(id, repository.getSelected()?.id)
        repository.remove(id)
        assertNull(repository.getSelected())
    }

    private class TestDao : ServerInstanceDao {
        var row: ServerInstanceEntity? = null
        override fun getAllFlow() = flowOf(listOfNotNull(row))
        override suspend fun getAll() = listOfNotNull(row)
        override fun getActiveFlow() = flowOf(row?.takeIf { it.isActive })
        override suspend fun getActive() = row?.takeIf { it.isActive }
        override suspend fun getById(id: Long) = row?.takeIf { it.id == id }
        override suspend fun insert(entity: ServerInstanceEntity): Long {
            row = entity.copy(id = 7)
            return 7
        }
        override suspend fun update(entity: ServerInstanceEntity) { row = entity }
        override suspend fun delete(entity: ServerInstanceEntity) { row = null }
        override suspend fun deactivateAll() { row = row?.copy(isActive = false) }
        override suspend fun activateById(id: Long) { row = getById(id)?.copy(isActive = true) }
    }
}
