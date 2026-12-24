package com.bbpillow.haku

import kotlin.test.Test
import kotlin.test.assertEquals

class PcThreadListTest {
  private fun id(n: Int) = n.toString().padStart(32, '0')

  @Test
  fun keepsTheNewestOnePerChatAndForgetsByTask() {
    var list = emptyList<Pair<Long, String>>()
    for (n in 1..PcThreadList.MAX) list = PcThreadList.add(list, n.toLong(), id(n))
    list = PcThreadList.add(list, 1L, id(99)) // chat 1 is newest again
    list = PcThreadList.add(list, 100L, id(100))
    assertEquals(PcThreadList.MAX, list.size)
    assertEquals(3L, list.first().first) // chat 2 was the oldest
    assertEquals(listOf(id(99)), list.filter { it.first == 1L }.map { it.second })
    assertEquals(emptyList(), PcThreadList.forget(list, id(99)).filter { it.first == 1L })
    assertEquals(list, PcThreadList.decode(PcThreadList.encode(list)))
  }

  @Test
  fun garbageIsIgnored() {
    assertEquals(emptyList(), PcThreadList.decode(null))
    assertEquals(emptyList(), PcThreadList.decode(""))
    assertEquals(listOf(5L to id(5)), PcThreadList.decode("x;1:short;abc:${id(1)};:;5:${id(5)};7"))
  }
}
