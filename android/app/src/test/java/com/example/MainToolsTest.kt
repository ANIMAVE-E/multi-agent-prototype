package com.example
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.network.EndpointClient
import com.example.data.repository.MultiAgentRepository
import kotlinx.coroutines.test.runTest
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class) @Config(sdk=[36])
class MainToolsTest {
 @Test fun metaCreateEmployeeToolCall_createsEmployeeInDb() = runTest {
  val ctx=ApplicationProvider.getApplicationContext<Context>()
  val db=Room.inMemoryDatabaseBuilder(ctx,AppDatabase::class.java).allowMainThreadQueries().build()
  var call=0; val payloads=mutableListOf<JSONObject>()
  val mock=OkHttpClient.Builder().addInterceptor(Interceptor{chain->
   val req=chain.request(); val buf=Buffer(); req.body?.writeTo(buf); payloads.add(JSONObject(buf.readUtf8())); call++
   val body=if(call==1) """{"output":[{"type":"function_call","call_id":"c1","name":"create_employee","arguments":"{\"name\":\"Nova\",\"role\":\"Researcher\",\"model\":\"muse-spark-1.1\",\"effort\":\"Low\",\"persona\":\"helper\"}"}],"usage":{"input_tokens":5,"output_tokens":5}}"""
    else """{"output_text":"Created Nova.","output":[{"type":"message","content":[{"type":"output_text","text":"Created Nova."}]}],"usage":{"input_tokens":5,"output_tokens":5}}"""
   Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
  }).build()
  val repo=MultiAgentRepository(db,AppPreferences(ctx),EndpointClient(mock))
  val main=AgentEntity("main-agent","Main Agent","Leader","cpu","Meta","https://api.meta.ai/v1","k","muse-wonder-1.0","Low",sortOrder=0,isDefault=true)
  db.agentDao().upsert(main)
  val thread=ChatThreadEntity("t1","New chat",main.id,1L,1L); db.chatDao().upsertThread(thread)
  val out=repo.sendMessageWithDelegation(thread,main,listOf(main),"create one employee")
  val tools=payloads[0].getJSONArray("tools"); val names=(0 until tools.length()).map{tools.getJSONObject(it).getString("name")}
  assertTrue(names.containsAll(listOf("create_employee","update_employee","delete_employee","give_task_to_agent","inspect_run","continue_run","create_artifact","publish_artifact","site_access","show_output","draw_diagram","draw_chart","mcp_call","app_action")))
  assertEquals("auto",payloads[0].getString("tool_choice"))
  assertTrue(db.agentDao().getAll().any{it.name=="Nova" && !it.isLeader})
  assertEquals("Created Nova.",out.replyMessage.content)
  // follow-up payload carries function_call_output
  assertTrue(payloads[1].toString().contains("function_call_output"))
  db.close()
 }

 @Test fun employeeDirectChat_getsDiagramToolsAndRendersCard() = runTest {
  val ctx=ApplicationProvider.getApplicationContext<Context>()
  val db=Room.inMemoryDatabaseBuilder(ctx,AppDatabase::class.java).allowMainThreadQueries().build()
  var call=0; val payloads=mutableListOf<JSONObject>()
  val mock=OkHttpClient.Builder().addInterceptor(Interceptor{chain->
   val req=chain.request(); val buf=Buffer(); req.body?.writeTo(buf); payloads.add(JSONObject(buf.readUtf8())); call++
   val body=if(call==1) """{"output":[{"type":"function_call","call_id":"c1","name":"draw_diagram","arguments":"{\"title\":\"AWS\",\"content\":\"A[Users] --> B[Route 53]\\nB --> C[ALB]\"}"}],"usage":{"input_tokens":5,"output_tokens":5}}"""
    else """{"output_text":"Diagram drawn.","output":[{"type":"message","content":[{"type":"output_text","text":"Diagram drawn."}]}],"usage":{"input_tokens":5,"output_tokens":5}}"""
   Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
  }).build()
  val repo=MultiAgentRepository(db,AppPreferences(ctx),EndpointClient(mock))
  val alex=AgentEntity("emp-alex","Alex","Employee","sparkle","Meta","https://api.meta.ai/v1","k","muse-spark-1.1","Low",sortOrder=1)
  db.agentDao().upsert(alex)
  val thread=ChatThreadEntity("t2","New chat",alex.id,1L,1L); db.chatDao().upsertThread(thread)
  val out=repo.sendMessageWithDelegation(thread,alex,listOf(alex),"draw the dia gram")
  val tools=payloads[0].getJSONArray("tools"); val names=(0 until tools.length()).map{tools.getJSONObject(it).getString("name")}
  assertTrue(names.containsAll(listOf("draw_diagram","show_output","draw_chart","mcp_call","create_artifact")))
  assertFalse(names.contains("app_action"))
  assertFalse(names.contains("create_employee"))
  assertTrue(payloads[0].toString().contains("dia gram"))
  assertNotNull(out.replyMessage.diagramJson)
  assertTrue(out.replyMessage.diagramJson!!.contains("Route 53"))
  // app_action clear_diagram backing: output card removed, text stays
  assertEquals(1, db.chatDao().clearOutputJson(thread.id, "%\"kind\":\"diagram\"%"))
  assertTrue(db.chatDao().getMessages(thread.id).all { it.diagramJson.isNullOrBlank() })
  db.close()
 }
}
