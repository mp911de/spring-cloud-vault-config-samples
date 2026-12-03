/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package example.mongodb;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.UndeclaredThrowableException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCredential;
import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;

import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.vault.VaultException;
import org.springframework.vault.core.lease.SecretLeaseContainer;
import org.springframework.vault.core.lease.domain.RequestedSecret;
import org.springframework.vault.core.lease.event.LeaseErrorListener;
import org.springframework.vault.core.lease.event.LeaseListener;
import org.springframework.vault.core.lease.event.SecretLeaseCreatedEvent;
import org.springframework.vault.core.lease.event.SecretLeaseEvent;
import org.springframework.vault.core.lease.event.SecretLeaseExpiredEvent;

/**
 * Proof of concept factory for a {@link MongoClient} proxy that creates a new
 * client for each credential obtained from Vault. Calls carrying a
 * {@link ClientSession} are routed to the client that started the session, all
 * other calls use the client for the most recent credential. A retired client
 * is closed after its last session has been closed and the grace period has
 * passed.
 *
 * @author Mark Paluch
 */
public class MongoClientProxyFactory {

	private static final Log logger = LogFactory.getLog(MongoClientProxyFactory.class);

	private final MongoClientSettings settings;

	private @Nullable SecretLeaseContainer leaseContainer;

	private @Nullable ClassLoader classLoader;

	private String userNameKey = "username";

	private String passwordKey = "password";

	private String authenticationDatabase = "admin";

	private Duration gracePeriod = Duration.ofSeconds(5);

	public MongoClientProxyFactory(MongoClientSettings settings) {
		this.settings = settings;
	}

	public MongoClientProxyFactory leaseContainer(SecretLeaseContainer leaseContainer) {
		this.leaseContainer = leaseContainer;
		return this;
	}

	public MongoClientProxyFactory classLoader(ClassLoader classLoader) {
		this.classLoader = classLoader;
		return this;
	}

	public MongoClientProxyFactory userNameKey(String userNameKey) {
		this.userNameKey = userNameKey;
		return this;
	}

	public MongoClientProxyFactory passwordKey(String passwordKey) {
		this.passwordKey = passwordKey;
		return this;
	}

	public MongoClientProxyFactory authenticationDatabase(String authenticationDatabase) {
		this.authenticationDatabase = authenticationDatabase;
		return this;
	}

	public MongoClientProxyFactory gracePeriod(Duration gracePeriod) {
		this.gracePeriod = gracePeriod;
		return this;
	}

	public MongoClient build(RequestedSecret secret) {

		Assert.state(leaseContainer != null, "SecretLeaseContainer must be set");

		MongoClientInvocationHandler handler = new MongoClientInvocationHandler(this, leaseContainer, secret);
		handler.start();

		return (MongoClient) Proxy.newProxyInstance(handler.classLoader, new Class<?>[] {MongoClient.class}, handler);
	}

	static class MongoClientInvocationHandler implements InvocationHandler, LeaseListener, LeaseErrorListener {

		private final MongoClientSettings settings;

		private final SecretLeaseContainer leaseContainer;

		private final ClassLoader classLoader;

		private final String userNameKey;

		private final String passwordKey;

		private final String authenticationDatabase;

		private final Duration gracePeriod;

		private final RequestedSecret secret;

		private final Map<Object, ClientHolder> clients = new ConcurrentHashMap<>();

		private volatile @Nullable ClientHolder current;

		private volatile @Nullable RuntimeException error;

		MongoClientInvocationHandler(MongoClientProxyFactory factory, SecretLeaseContainer leaseContainer,
				RequestedSecret secret) {
			this.settings = factory.settings;
			this.leaseContainer = leaseContainer;
			this.classLoader = factory.classLoader == null ? ClassUtils.getDefaultClassLoader() : factory.classLoader;
			this.userNameKey = factory.userNameKey;
			this.passwordKey = factory.passwordKey;
			this.authenticationDatabase = factory.authenticationDatabase;
			this.gracePeriod = factory.gracePeriod;
			this.secret = secret;
		}

		void start() {
			leaseContainer.addLeaseListener(this);
			leaseContainer.addErrorListener(this);
			leaseContainer.addRequestedSecret(secret);
		}

		@Override
		public void onLeaseError(SecretLeaseEvent leaseEvent, Exception exception) {
			if (secret.equals(leaseEvent.getSource())) {
				error = exception instanceof RuntimeException re ? re : new UndeclaredThrowableException(exception);
			}
		}

		@Override
		public void onLeaseEvent(SecretLeaseEvent leaseEvent) {

			if (!secret.equals(leaseEvent.getSource())) {
				return;
			}

			if (leaseEvent instanceof SecretLeaseExpiredEvent expired) {
				error = new VaultException(
						"Lease '%s' for secret '%s' has expired".formatted(expired.getLease(), expired.getSource()));
			}

			if (leaseEvent instanceof SecretLeaseCreatedEvent created) {
				try {
					activate(created.getSecrets());
					error = null;
				} catch (RuntimeException e) {
					error = e;
				}
			}
		}

		private void activate(Map<String, Object> secrets) {

			MongoCredential credential = MongoCredential.createCredential(secrets.get(userNameKey).toString(),
					authenticationDatabase, secrets.get(passwordKey).toString().toCharArray());
			MongoClient client = MongoClients
					.create(MongoClientSettings.builder(settings).credential(credential).build());
			logger.info("Created new MongoClient '%s' using '%s'".formatted(client, secrets));

			ClientHolder holder = new ClientHolder(client);
			clients.put(client, holder);

			ClientHolder previous = this.current;
			this.current = holder;
			if (previous != null) {
				logger.info("Deactivating previous MongoClient '%s'".formatted(previous.client));
				previous.release();
			}
		}

		@Override
		public @Nullable Object invoke(Object proxy, Method method, @Nullable Object[] args) {

			switch (method.getName()) {
			case "equals" -> {
				return args != null && proxy == args[0];
			}
			case "hashCode" -> {
				return System.identityHashCode(proxy);
			}
			case "toString" -> {
				return "MongoClient proxy for " + secret;
			}
			case "close" -> {
				leaseContainer.removeLeaseListener(this);
				leaseContainer.removeLeaseErrorListener(this);
				clients.values().forEach(ClientHolder::close);
				return null;
			}
			}

			if (method.getReturnType() == MongoDatabase.class) {
				return RoutingInvocationHandler.newProxyInstance(this, MongoDatabase.class,
						List.of(new MethodInvocation(method, args)));
			}

			ClientHolder holder = route(args);

			if (method.getName().equals("startSession")) {
				return holder.track((ClientSession) ReflectionUtils.invokeMethod(method, holder.client, args));
			}

			return ReflectionUtils.invokeMethod(method, holder.client, args);
		}

		ClientHolder route(@Nullable Object[] args) {

			RuntimeException e = error;
			if (e != null) {
				throw e;
			}

			if (args != null) {
				for (Object arg : args) {
					if (arg instanceof ClientSession session) {
						ClientHolder holder = clients.get(session.getOriginator());
						if (holder == null) {
							throw new IllegalStateException("MongoClient that started the ClientSession is closed");
						}
						return holder;
					}
				}
			}

			ClientHolder holder = this.current;
			if (holder == null) {
				throw new IllegalStateException("No MongoClient available yet");
			}
			return holder;
		}

		class ClientHolder {

			private final MongoClient client;

			private final AtomicLong references = new AtomicLong(1);

			private final AtomicBoolean closed = new AtomicBoolean();

			ClientHolder(MongoClient client) {
				this.client = client;
			}

			ClientSession track(ClientSession session) {

				references.incrementAndGet();
				AtomicBoolean released = new AtomicBoolean();

				return (ClientSession) Proxy.newProxyInstance(classLoader, new Class<?>[] {ClientSession.class},
						(proxy, method, args) -> {
							switch (method.getName()) {
							case "equals" -> {
								return args != null && proxy == args[0];
							}
							case "hashCode" -> {
								return System.identityHashCode(proxy);
							}
							}
							Object result = ReflectionUtils.invokeMethod(method, session, args);
							if (method.getName().equals("close") && released.compareAndSet(false, true)) {
								release();
							}
							return result;
						});
			}

			void release() {
				if (references.decrementAndGet() == 0) {
					CompletableFuture.runAsync(this::close,
							CompletableFuture.delayedExecutor(gracePeriod.toMillis(), TimeUnit.MILLISECONDS));
				}
			}

			void close() {
				if (closed.compareAndSet(false, true)) {
					logger.info("Closing MongoClient '%s'".formatted(client));
					clients.remove(client);
					client.close();
				}
			}

		}

	}

	/**
	 * A call recorded on the way from the {@link MongoClient} to a
	 * {@link MongoDatabase} or {@link MongoCollection}, replayed on whichever
	 * client a later call is routed to.
	 */
	record MethodInvocation(Method method, @Nullable Object[] args) {

		Object apply(Object target) {
			return ReflectionUtils.invokeMethod(method, target, args);
		}

	}

	static class RoutingInvocationHandler implements InvocationHandler {

		private final MongoClientInvocationHandler client;

		private final List<MethodInvocation> path;

		RoutingInvocationHandler(MongoClientInvocationHandler client, List<MethodInvocation> path) {
			this.client = client;
			this.path = path;
		}

		@Override
		public @Nullable Object invoke(Object proxy, Method method, @Nullable Object[] args) {

			switch (method.getName()) {
			case "equals" -> {
				return args != null && proxy == args[0];
			}
			case "hashCode" -> {
				return System.identityHashCode(proxy);
			}
			case "toString" -> {
				return "Routing proxy for " + path.stream().map(it -> it.method().getName()).toList();
			}
			}

			Class<?> returnType = method.getReturnType();
			if (returnType == MongoDatabase.class || returnType == MongoCollection.class) {
				List<MethodInvocation> next = new ArrayList<>(path);
				next.add(new MethodInvocation(method, args));
				return newProxyInstance(client, returnType, next);
			}

			Object target = client.route(args).client;
			for (MethodInvocation methodInvocation : path) {
				target = methodInvocation.apply(target);
			}

			return ReflectionUtils.invokeMethod(method, target, args);
		}


		static Object newProxyInstance(MongoClientInvocationHandler client, Class<?> type,
				List<MethodInvocation> path) {
			return Proxy.newProxyInstance(client.classLoader, new Class<?>[] {type},
					new RoutingInvocationHandler(client, path));
		}

	}

}
