package com.bbpillow.haku.network.external

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanIpPolicyTest {
  @Test fun acceptsPrivateLanIpv4Ranges() {
    val privateIps = listOf(
      "10.0.0.1",
      "10.255.255.254",
      "172.16.0.1",
      "172.31.255.254",
      "192.168.0.1",
      "192.168.1.25",
      "192.168.255.254",
      "169.254.1.1",
      "169.254.254.254",
    )
    for (ip in privateIps) {
      val bytes = LanIpPolicy.parseIpv4(ip)!!
      assertTrue(LanIpPolicy.isPrivateLanIpv4(bytes), ip)
      assertFalse(LanIpPolicy.isLoopbackIpv4(bytes), ip)
      assertTrue(LanIpPolicy.isValidBindIpv4(bytes, allowLoopback = false), ip)
      assertTrue(LanIpPolicy.isAllowedPeerIpv4(bytes, allowLoopback = false), ip)
      assertTrue(LanIpPolicy.isValidBindIpv4(bytes, allowLoopback = true), ip)
      assertTrue(LanIpPolicy.isAllowedPeerIpv4(bytes, allowLoopback = true), ip)
    }
  }

  @Test fun rejectsPublicCgnatAndUnspecifiedIpv4() {
    val rejectedIps = listOf(
      "0.0.0.0",
      "100.64.0.1",
      "100.127.255.254",
      "172.15.255.255",
      "172.32.0.1",
      "192.167.1.1",
      "192.169.1.1",
      "8.8.8.8",
      "1.1.1.1",
      "203.0.113.5",
      "224.0.0.1",
      "239.255.255.250",
      "255.255.255.255",
    )
    for (ip in rejectedIps) {
      val bytes = LanIpPolicy.parseIpv4(ip)!!
      assertFalse(LanIpPolicy.isPrivateLanIpv4(bytes), ip)
      assertFalse(LanIpPolicy.isLoopbackIpv4(bytes), ip)
      assertFalse(LanIpPolicy.isValidBindIpv4(bytes, allowLoopback = false), ip)
      assertFalse(LanIpPolicy.isValidBindIpv4(bytes, allowLoopback = true), ip)
      assertFalse(LanIpPolicy.isAllowedPeerIpv4(bytes, allowLoopback = false), ip)
      assertFalse(LanIpPolicy.isAllowedPeerIpv4(bytes, allowLoopback = true), ip)
    }
    for (badLen in listOf(byteArrayOf(), byteArrayOf(10, 0, 0), ByteArray(16))) {
      assertFalse(LanIpPolicy.isPrivateLanIpv4(badLen))
      assertFalse(LanIpPolicy.isLoopbackIpv4(badLen))
      assertFalse(LanIpPolicy.isValidBindIpv4(badLen, allowLoopback = true))
      assertFalse(LanIpPolicy.isAllowedPeerIpv4(badLen, allowLoopback = true))
    }
  }

  @Test fun loopbackAllowedOnlyWhenFlagSet() {
    for (ip in listOf("127.0.0.1", "127.0.1.1", "127.255.255.254")) {
      val bytes = LanIpPolicy.parseIpv4(ip)!!
      assertTrue(LanIpPolicy.isLoopbackIpv4(bytes), ip)
      assertFalse(LanIpPolicy.isPrivateLanIpv4(bytes), ip)
      assertFalse(LanIpPolicy.isValidBindIpv4(bytes, allowLoopback = false), ip)
      assertTrue(LanIpPolicy.isValidBindIpv4(bytes, allowLoopback = true), ip)
      assertFalse(LanIpPolicy.isAllowedPeerIpv4(bytes, allowLoopback = false), ip)
      assertTrue(LanIpPolicy.isAllowedPeerIpv4(bytes, allowLoopback = true), ip)
    }
  }

  @Test fun parsesIpv4Strictly() {
    assertContentEquals(
      byteArrayOf(192.toByte(), 168.toByte(), 1, 1),
      LanIpPolicy.parseIpv4("192.168.1.1"),
    )
    assertContentEquals(byteArrayOf(0, 0, 0, 0), LanIpPolicy.parseIpv4("0.0.0.0"))
    assertContentEquals(
      byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte()),
      LanIpPolicy.parseIpv4("255.255.255.255"),
    )
    val invalid = listOf(
      "",
      " ",
      "192.168.1",
      "192.168.1.1.1",
      "192.168..1",
      ".192.168.1.1",
      "192.168.1.1.",
      "192.168.1.256",
      "192.168.01.1",
      "00.0.0.0",
      "+192.168.1.1",
      "-1.0.0.0",
      " 192.168.1.1",
      "192.168.1.1 ",
      "192.168.1.1:8765",
      "192.168.1.1/24",
      "localhost",
      "::1",
      "[::1]",
      "192.168.1.a",
    )
    for (bad in invalid) {
      assertNull(LanIpPolicy.parseIpv4(bad), bad)
    }
  }
}
