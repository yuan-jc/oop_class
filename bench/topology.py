"""网络命名空间与 veth 拓扑：每个服务端独立 netns，通过桥接网络互联。"""
import shutil
import subprocess


class Topology:
    def __init__(self, token, servers):
        self.token = token
        self.servers = servers
        self.bridge_ns = "rb-b-" + token
        self.server_ns = ["rb-s%d-%s" % (i, token) for i in range(1, servers + 1)]
        self.subscriber_ns = "rb-c-" + token
        self.publisher_ns = "rb-p-" + token
        self.subscriber_ip = "10.203.0.2"
        self.publisher_ip = "10.203.0.3"
        self.server_ip = ["10.203.0.%d" % (10 + i) for i in range(1, servers + 1)]
        self.subnet = "10.203.0.0/24"
        self.created = []

    def command(self, argv, namespace=None, check=True, capture_output=True, text=True):
        if namespace:
            argv = ["ip", "netns", "exec", namespace] + list(argv)
        return subprocess.run(argv, check=check, text=text, capture_output=capture_output)

    def create(self):
        try:
            for namespace in [self.bridge_ns] + self.server_ns + [self.subscriber_ns, self.publisher_ns]:
                self.command(["ip", "netns", "add", namespace])
                self.created.append(namespace)
                self.command(["ip", "link", "set", "lo", "up"], namespace)
            self.command(["ip", "link", "add", "br0", "type", "bridge"], self.bridge_ns)
            self.command(["ip", "link", "set", "br0", "up"], self.bridge_ns)

            endpoints = []
            for index, (namespace, address) in enumerate(zip(
                    self.server_ns + [self.subscriber_ns, self.publisher_ns],
                    self.server_ip + [self.subscriber_ip, self.publisher_ip]), start=1):
                port = "br-%d" % index
                endpoints.append((namespace, port, address))
            for namespace, port, address in endpoints:
                self.command(["ip", "link", "add", "eth0", "type", "veth", "peer", "name", port], namespace)
                self.command(["ip", "link", "set", port, "netns", self.bridge_ns], namespace)
                self.command(["ip", "link", "set", "eth0", "up"], namespace)
                self.command(["ip", "addr", "add", address + "/24", "dev", "eth0"], namespace)
                self.command(["ip", "link", "set", port, "master", "br0"], self.bridge_ns)
                self.command(["ip", "link", "set", port, "up"], self.bridge_ns)
        except Exception:
            self.teardown()
            raise

    def disable_offload(self):
        """关闭测试接口的分段/聚合卸载，便于逐帧核算；仅作用于新建的 veth。"""
        result = {}
        if not shutil.which("ethtool"):
            return {"warning": "未安装 ethtool，抓包可能受聚合卸载影响"}
        for namespace in self.server_ns + [self.subscriber_ns, self.publisher_ns]:
            command = ["ethtool", "-K", "eth0", "tso", "off", "gso", "off", "gro", "off"]
            try:
                completed = self.command(command, namespace)
                result[namespace] = {"disabled": True, "detail": completed.stderr}
            except subprocess.CalledProcessError as failure:
                result[namespace] = {"disabled": False, "detail": failure.stderr}
        return result

    def cluster_capture_expressions(self):
        expressions = {}
        for index, address in enumerate(self.server_ip):
            others = [value for other, value in enumerate(self.server_ip) if other != index]
            if not others:
                continue
            expressions[index + 1] = ("tcp and src host " + address + " and ("
                                      + " or ".join("dst host " + value for value in others) + ")")
        return expressions

    def teardown(self):
        for namespace in reversed(self.created):
            self.command(["ip", "netns", "del", namespace], check=False)
        self.created = []
