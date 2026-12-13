package com.flarego.platform

import com.flarego.core.cloudflare.*
import com.flarego.core.ports.*
import com.flarego.core.model.CloudFailure
import com.flarego.core.model.CloudFailureCode

/** Resolve before each request, even for cached sessions. Never replay a business request after 401. */
class RenewingHttpTransport(
    private val token: suspend () -> String,
    private val transport: (String) -> HttpTransport,
) : DispatchGuardedTransport {
    override suspend fun execute(request: HttpRequest): HttpResponse = resolve(request, false).execute(request)

    override suspend fun executeAtDispatch(request: HttpRequest, beforeDispatch: () -> Unit): HttpResponse {
        val delegate = resolve(request, true) as DispatchGuardedTransport
        return delegate.executeAtDispatch(request, beforeDispatch)
    }

    private suspend fun resolve(request: HttpRequest, guarded: Boolean): HttpTransport = try {
        val delegate = transport(token())
        if (guarded && delegate !is DispatchGuardedTransport) {
            throw CloudFailure(CloudFailureCode.UNSUPPORTED_CAPABILITY, "当前连接不支持发送前校验，已拒绝写入")
        }
        delegate
    } catch (failure: Throwable) {
        OwnedResources(request.payload).closeAllOnIo()?.let(failure::addSuppressed)
        throw failure
    }
}

class RenewingTransferPort(
    private val token: suspend () -> String,
    private val transfer: (String) -> TransferPort,
) : TransferPort {
    override suspend fun download(request: HttpRequest, sink: ByteSink): HttpResponseHead {
        val delegate = try { transfer(token()) } catch (failure: Throwable) {
            OwnedResources(request.payload, sink).closeAllOnIo()?.let(failure::addSuppressed)
            throw failure
        }
        return delegate.download(request, sink)
    }
}
