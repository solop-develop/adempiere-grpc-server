/************************************************************************************
 * Copyright (C) 2012-present E.R.P. Consultores y Asociados, C.A.                  *
 * This program is free software: you can redistribute it and/or modify             *
 * it under the terms of the GNU General Public License as published by             *
 * the Free Software Foundation, either version 2 of the License, or                *
 * (at your option) any later version.                                              *
 * This program is distributed in the hope that it will be useful,                  *
 * but WITHOUT ANY WARRANTY; without even the implied warranty of                   *
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the                     *
 * GNU General Public License for more details.                                     *
 * You should have received a copy of the GNU General Public License                *
 * along with this program. If not, see <https://www.gnu.org/licenses/>.            *
 ************************************************************************************/
package org.spin.server;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;

/**
 * Limits how many calls of the expensive methods run at the same time, so a client that repeats
 * a request without waiting for the response can not take all the database connections.
 * The exceeded calls are rejected at once with RESOURCE_EXHAUSTED (HTTP 429), they do not wait.
 * It must be the last interceptor added to the server: gRPC runs the last one first, and the
 * authorization interceptor already needs a database connection.
 */
public class ConcurrencyLimitInterceptor implements ServerInterceptor {

	private static final Logger logger = Logger.getLogger(ConcurrencyLimitInterceptor.class.getName());

	/**	Calls of the same method running at the same time for one session, 0 = without limit	*/
	public static final String ENV_LIMIT_BY_SESSION = "CONCURRENCY_LIMIT_BY_SESSION";
	/**	Calls of all limited methods running at the same time, 0 = without limit	*/
	public static final String ENV_LIMIT_GLOBAL = "CONCURRENCY_LIMIT_GLOBAL";
	/**	Limited methods separated by comma: package.Service/Method	*/
	public static final String ENV_LIMITED_METHODS = "CONCURRENCY_LIMITED_METHODS";

	private static final int DEFAULT_LIMIT_BY_SESSION = 4;
	private static final int DEFAULT_LIMIT_GLOBAL = 30;
	private static final String DEFAULT_LIMITED_METHODS = "data.Store/ListOrders,data.Store/ListProductPrice";

	private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

	private final int limitBySession;
	private final int limitGlobal;
	private final Set<String> limitedMethods;

	private final AtomicInteger runningCalls = new AtomicInteger();
	/**	Only has the sessions with running calls	*/
	private final Map<String, Integer> runningCallsBySession = new ConcurrentHashMap<String, Integer>();

	public ConcurrencyLimitInterceptor() {
		this(
			getLimit(ENV_LIMIT_BY_SESSION, DEFAULT_LIMIT_BY_SESSION),
			getLimit(ENV_LIMIT_GLOBAL, DEFAULT_LIMIT_GLOBAL),
			System.getenv().getOrDefault(ENV_LIMITED_METHODS, DEFAULT_LIMITED_METHODS)
		);
	}

	public ConcurrencyLimitInterceptor(int limitBySession, int limitGlobal, String limitedMethods) {
		this.limitBySession = limitBySession;
		this.limitGlobal = limitGlobal;
		this.limitedMethods = Arrays.stream(limitedMethods.split(","))
			.map(String::trim)
			.filter(method -> !method.isEmpty())
			.collect(Collectors.toSet())
		;
		logger.info("Concurrency limit by session: " + limitBySession + ", global: " + limitGlobal + ", methods: " + this.limitedMethods);
	}

	private static int getLimit(String variableName, int defaultValue) {
		String value = System.getenv(variableName);
		if (value == null || value.trim().isEmpty()) {
			return defaultValue;
		}
		try {
			return Math.max(0, Integer.parseInt(value.trim()));
		} catch (NumberFormatException e) {
			logger.warning("Invalid value of " + variableName + ": " + value + ", using " + defaultValue);
			return defaultValue;
		}
	}

	@Override
	public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
		final String methodName = call.getMethodDescriptor().getFullMethodName();
		if (!this.limitedMethods.contains(methodName)) {
			return next.startCall(call, headers);
		}

		final String token = headers.get(AUTHORIZATION);
		//	Without token the authorization interceptor rejects the call
		final String sessionKey = methodName + "|" + (token == null ? "" : token);
		if (!acquireSession(sessionKey)) {
			return reject(call, methodName, "session");
		}
		if (!acquireGlobal()) {
			releaseSession(sessionKey);
			return reject(call, methodName, "global");
		}

		//	A call can finish by more than one way, but it only releases once
		final AtomicBoolean isReleased = new AtomicBoolean();
		final Runnable release = () -> {
			if (isReleased.compareAndSet(false, true)) {
				this.runningCalls.decrementAndGet();
				releaseSession(sessionKey);
			}
		};

		try {
			return new ForwardingServerCallListener.SimpleForwardingServerCallListener<ReqT>(next.startCall(call, headers)) {
				@Override
				public void onHalfClose() {
					try {
						super.onHalfClose();
					} catch (RuntimeException | Error e) {
						release.run();
						throw e;
					}
				}

				//	gRPC notifies it after the service method ends, so an abandoned call
				//	keeps its place while it is still working
				@Override
				public void onCancel() {
					try {
						super.onCancel();
					} finally {
						release.run();
					}
				}

				@Override
				public void onComplete() {
					try {
						super.onComplete();
					} finally {
						release.run();
					}
				}
			};
		} catch (RuntimeException | Error e) {
			release.run();
			throw e;
		}
	}

	private boolean acquireGlobal() {
		if (this.runningCalls.incrementAndGet() > this.limitGlobal && this.limitGlobal > 0) {
			this.runningCalls.decrementAndGet();
			return false;
		}
		return true;
	}

	private boolean acquireSession(String sessionKey) {
		final int running = this.runningCallsBySession.merge(sessionKey, 1, Integer::sum);
		if (running > this.limitBySession && this.limitBySession > 0) {
			releaseSession(sessionKey);
			return false;
		}
		return true;
	}

	private void releaseSession(String sessionKey) {
		this.runningCallsBySession.computeIfPresent(sessionKey, (key, running) -> running > 1 ? running - 1 : null);
	}

	private <ReqT, RespT> ServerCall.Listener<ReqT> reject(ServerCall<ReqT, RespT> call, String methodName, String limitName) {
		logger.warning("Too many calls of " + methodName + " at the same time, rejected by the " + limitName + " limit");
		call.close(
			Status.RESOURCE_EXHAUSTED.withDescription("Too many requests at the same time, please wait for the previous ones"),
			new Metadata()
		);
		return new ServerCall.Listener<ReqT>() {
			// noop
		};
	}

}
