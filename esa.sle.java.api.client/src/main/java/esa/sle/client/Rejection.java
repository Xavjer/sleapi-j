package esa.sle.client;

import java.io.Serializable;

/**
 * Why a provider rejected an operation, as the CCSDS diagnostic of the negative return says. The same
 * types describe what a provider of this API rejects with and what a user of it receives:
 * {@link SleException#rejection()} carries it, so a user can tell, for example, an association that
 * is already bound (try again later) from one it may not bind at all.
 *
 * <pre>{@code
 * try
 * {
 *     raf.bind().join();
 * }
 * catch (CompletionException e)
 * {
 *     if (e.getCause() instanceof SleException sle
 *         && sle.rejection(BindRejection.class).orElse(null) == BindRejection.ALREADY_BOUND)
 *     {
 *         retryLater();
 *     }
 * }
 * }</pre>
 */
public sealed interface Rejection extends Serializable
    permits BindRejection, CommonRejection, ParameterRejection, StatusReportRejection, StartRejection,
    ThrowEventRejection, CltuProvider.StartRejection, CltuProvider.TransferRejection, FspProvider.StartRejection,
    FspProvider.TransferRejection, FspProvider.DirectiveRejection
{
}
