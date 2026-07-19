package io.gaelium.wallet.ui.scanqr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanQrViewModelTest {

    @Test
    fun `init state is Idle`() {
        val vm = ScanQrViewModel()
        assertEquals(ScanQrUiState.Idle, vm.state.value)
    }

    @Test
    fun `onPermissionResult granted transitions to Scanning`() {
        val vm = ScanQrViewModel()
        vm.onPermissionResult(granted = true, permanentlyDenied = false)
        assertEquals(ScanQrUiState.Scanning, vm.state.value)
    }

    @Test
    fun `onPermissionResult denied not permanent transitions to PermissionRequired`() {
        val vm = ScanQrViewModel()
        vm.onPermissionResult(granted = false, permanentlyDenied = false)
        assertEquals(ScanQrUiState.PermissionRequired, vm.state.value)
    }

    @Test
    fun `onPermissionResult denied permanent transitions to PermissionPermanentlyDenied`() {
        val vm = ScanQrViewModel()
        vm.onPermissionResult(granted = false, permanentlyDenied = true)
        assertEquals(ScanQrUiState.PermissionPermanentlyDenied, vm.state.value)
    }

    @Test
    fun `onScanSuccess transitions to Scanned with payload`() {
        val vm = ScanQrViewModel()
        vm.onPermissionResult(granted = true, permanentlyDenied = false)
        vm.onScanSuccess("abc")
        assertTrue(vm.state.value is ScanQrUiState.Scanned)
        assertEquals("abc", (vm.state.value as ScanQrUiState.Scanned).payload)
    }

    @Test
    fun `onScanError transitions to Error with message`() {
        val vm = ScanQrViewModel()
        vm.onPermissionResult(granted = true, permanentlyDenied = false)
        vm.onScanError("boom")
        assertTrue(vm.state.value is ScanQrUiState.Error)
        assertEquals("boom", (vm.state.value as ScanQrUiState.Error).message)
    }

    @Test
    fun `reset from any state transitions to Idle`() {
        val vm = ScanQrViewModel()
        vm.onPermissionResult(granted = true, permanentlyDenied = false)
        vm.onScanSuccess("payload")
        assertEquals(ScanQrUiState.Scanned("payload"), vm.state.value)

        vm.reset()
        assertEquals(ScanQrUiState.Idle, vm.state.value)
    }
}
