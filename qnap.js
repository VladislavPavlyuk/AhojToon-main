'use strict';

var config = require('./config');

var VIDEO_EXT = {
  mp4: 1, m4v: 1, '3gp': 1, '3gpp': 1, mov: 1, avi: 1, mkv: 1,
  mpg: 1, mpeg: 1, wmv: 1, asf: 1, flv: 1, ts: 1, m2ts: 1, mts: 1,
  webm: 1, vob: 1, m4a: 1
};

var SKIP_NAMES = {
  '.': 1,
  '..': 1,
  '@Recycle': 1,
  '#recycle': 1,
  '@Recently-Snapshot': 1,
  '.@__thumb': 1,
  '.@upload_cache': 1,
  '@tmp': 1,
  '.DS_Store': 1
};

var EZ = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

function utf16to8(str) {
  var out = '';
  for (var i = 0; i < str.length; i++) {
    var c = str.charCodeAt(i);
    if (c >= 1 && c <= 127) {
      out += str.charAt(i);
    } else if (c > 2047) {
      out += String.fromCharCode(224 | ((c >> 12) & 15));
      out += String.fromCharCode(128 | ((c >> 6) & 63));
      out += String.fromCharCode(128 | (c & 63));
    } else {
      out += String.fromCharCode(192 | ((c >> 6) & 31));
      out += String.fromCharCode(128 | (c & 63));
    }
  }
  return out;
}

function ezEncode(str) {
  str = utf16to8(str);
  var out = '';
  var i = 0;
  var length = str.length;
  while (i < length) {
    var c1 = str.charCodeAt(i) & 255;
    i += 1;
    if (i === length) {
      out += EZ.charAt(c1 >> 2);
      out += EZ.charAt((c1 & 3) << 4);
      out += '==';
      break;
    }
    var c2 = str.charCodeAt(i) & 255;
    i += 1;
    if (i === length) {
      out += EZ.charAt(c1 >> 2);
      out += EZ.charAt(((c1 & 3) << 4) | ((c2 & 240) >> 4));
      out += EZ.charAt((c2 & 15) << 2);
      out += '=';
      break;
    }
    var c3 = str.charCodeAt(i) & 255;
    i += 1;
    out += EZ.charAt(c1 >> 2);
    out += EZ.charAt(((c1 & 3) << 4) | ((c2 & 240) >> 4));
    out += EZ.charAt(((c2 & 15) << 2) | ((c3 & 192) >> 6));
    out += EZ.charAt(c3 & 63);
  }
  return out;
}

function xmlTag(xml, tag) {
  var re = new RegExp('<' + tag + '>(?:<!\\[CDATA\\[)?([^\\]<]*)', 'i');
  var m = String(xml).match(re);
  return m ? m[1] : '';
}

function encodePath(value) {
  return encodeURIComponent(value).replace(/%2F/g, '/');
}

function httpGet(url, timeoutMs) {
  timeoutMs = timeoutMs || 20000;
  return new Promise(function (resolve, reject) {
    var xhr = new XMLHttpRequest();
    xhr.timeout = timeoutMs;
    xhr.onreadystatechange = function () {
      if (xhr.readyState !== 4) {
        return;
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(xhr.responseText || '');
      } else {
        reject(new Error('HTTP ' + xhr.status));
      }
    };
    xhr.ontimeout = function () {
      reject(new Error('timeout'));
    };
    xhr.onerror = function () {
      reject(new Error('network'));
    };
    xhr.open('GET', url, true);
    xhr.send(null);
  });
}

function httpPost(url, body, timeoutMs) {
  timeoutMs = timeoutMs || 20000;
  return new Promise(function (resolve, reject) {
    var xhr = new XMLHttpRequest();
    xhr.timeout = timeoutMs;
    xhr.onreadystatechange = function () {
      if (xhr.readyState !== 4) {
        return;
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(xhr.responseText || '');
      } else {
        reject(new Error('HTTP ' + xhr.status));
      }
    };
    xhr.ontimeout = function () {
      reject(new Error('timeout'));
    };
    xhr.onerror = function () {
      reject(new Error('network'));
    };
    xhr.open('POST', url, true);
    xhr.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded');
    xhr.send(body);
  });
}

function QnapClient() {
  this.base = 'http://' + config.host + ':' + config.port;
  this.sid = null;
}

QnapClient.prototype.cgi = function (pathAndQuery) {
  return this.base + '/cgi-bin/' + pathAndQuery;
};

QnapClient.prototype.login = function () {
  var self = this;
  var pwd = encodeURIComponent(ezEncode(config.password));
  var user = encodeURIComponent(config.user);
  var query = 'user=' + user + '&pwd=' + pwd + '&serviceKey=1&service=1';

  function takeSid(xml) {
    var passed = xmlTag(xml, 'authPassed');
    var sid = xmlTag(xml, 'authSid');
    if (xmlTag(xml, 'need_2sv') === '1') {
      throw new Error('2fa');
    }
    if (passed === '0' || !sid) {
      throw new Error('login');
    }
    self.sid = sid;
    return sid;
  }

  return httpPost(self.cgi('authLogin.cgi'), query)
    .then(takeSid)
    .catch(function () {
      return httpGet(self.cgi('authLogin.cgi?' + query)).then(takeSid);
    })
    .catch(function (err) {
      self.base = 'https://' + config.host;
      return httpPost(self.cgi('authLogin.cgi'), query)
        .then(takeSid)
        .catch(function () {
          return httpGet(self.cgi('authLogin.cgi?' + query)).then(takeSid);
        })
        .catch(function () {
          throw err;
        });
    });
};

QnapClient.prototype.ensureSid = function () {
  if (this.sid) {
    return Promise.resolve(this.sid);
  }
  return this.login();
};

QnapClient.prototype.fm = function (params) {
  var self = this;
  return self.ensureSid().then(function () {
    var q = [];
    var key;
    for (key in params) {
      if (params.hasOwnProperty(key) && params[key] !== undefined && params[key] !== null) {
        q.push(encodeURIComponent(key) + '=' + encodeURIComponent(String(params[key])));
      }
    }
    q.push('sid=' + encodeURIComponent(self.sid));
    return httpGet(self.cgi('filemanager/utilRequest.cgi?' + q.join('&')));
  }).then(function (text) {
    var json;
    try {
      json = JSON.parse(text);
    } catch (e) {
      throw new Error('parse');
    }
    if (json && (json.status === 4 || json.status === '4' || json.status === 0 || json.status === '0')) {
      self.sid = null;
      throw new Error('sid');
    }
    return json;
  });
};

QnapClient.prototype.withRetry = function (fn) {
  var self = this;
  return fn().catch(function (err) {
    if (err && (err.message === 'sid' || err.message === 'HTTP 401')) {
      self.sid = null;
      return self.login().then(fn);
    }
    throw err;
  });
};

QnapClient.prototype.listShares = function () {
  var self = this;
  return self.withRetry(function () {
    return self.fm({
      func: 'get_tree',
      is_iso: 0,
      node: 'share_root'
    });
  }).then(function (json) {
    var rows = Array.isArray(json) ? json : (json && json.datas) || [];
    var out = [];
    for (var i = 0; i < rows.length; i++) {
      var row = rows[i] || {};
      var name = row.text || row.filename || '';
      var path = row.id || row.path || ('/' + name);
      if (!name || SKIP_NAMES[name] || name.indexOf('@Recently') === 0) {
        continue;
      }
      if (row.iconCls === 'recycle' || /recycle/i.test(name)) {
        continue;
      }
      out.push({
        name: name,
        path: path,
        isFolder: true
      });
    }
    out.sort(function (a, b) {
      return rankShare(a.name) - rankShare(b.name) || a.name.localeCompare(b.name);
    });
    return out;
  });
};

function rankShare(name) {
  var n = String(name).toLowerCase();
  if (n === 'multimedia' || n === 'video' || n === 'videos' || n === 'movies') {
    return 0;
  }
  if (n === 'public' || n === 'home') {
    return 1;
  }
  return 2;
}

QnapClient.prototype.listPath = function (path) {
  var self = this;
  if (!path) {
    return self.listShares();
  }
  return self.withRetry(function () {
    return listAll(self, path);
  }).then(function (rows) {
    var folders = [];
    var videos = [];
    for (var i = 0; i < rows.length; i++) {
      var row = rows[i] || {};
      var name = row.filename || row.text || '';
      if (!name || name.charAt(0) === '.' || SKIP_NAMES[name]) {
        continue;
      }
      var isFolder = row.isfolder === 1 || row.isfolder === '1' || row.isfolder === true;
      var itemPath = joinPath(path, name);
      if (isFolder) {
        folders.push({
          name: name,
          path: itemPath,
          isFolder: true
        });
      } else if (isVideoName(name)) {
        videos.push({
          name: name,
          path: itemPath,
          isFolder: false,
          size: Number(row.filesize || 0)
        });
      }
    }
    folders.sort(byName);
    videos.sort(byName);
    return folders.concat(videos);
  });
};

function listAll(self, path) {
  var acc = [];
  function page(start) {
    return self.fm({
      func: 'get_list',
      is_iso: 0,
      list_mode: 'all',
      path: path,
      dir: 'ASC',
      limit: 1000,
      sort: 'filename',
      start: start,
      hidden_file: 0
    }).then(function (json) {
      var rows = (json && json.datas) || [];
      acc = acc.concat(rows);
      var total = Number((json && json.total) || acc.length);
      if (acc.length < total && rows.length > 0) {
        return page(acc.length);
      }
      return acc;
    });
  }
  return page(0);
}

QnapClient.prototype.thumbUrl = function (folderPath, filename) {
  if (!this.sid) {
    return null;
  }
  return this.cgi(
    'filemanager/utilRequest.cgi?func=get_thumb&sid=' +
      encodeURIComponent(this.sid) +
      '&path=' + encodePath(folderPath) +
      '&name=' + encodeURIComponent(filename) +
      '&size=320'
  );
};

QnapClient.prototype.downloadUrl = function (folderPath, filename) {
  if (!this.sid) {
    return null;
  }
  return this.cgi(
    'filemanager/utilRequest.cgi?func=download&sid=' +
      encodeURIComponent(this.sid) +
      '&isfolder=0&compress=0&source_total=1&source_path=' +
      encodePath(folderPath) +
      '&source_file=' + encodeURIComponent(filename)
  );
};

function dirname(path) {
  var idx = path.lastIndexOf('/');
  if (idx <= 0) {
    return '';
  }
  return path.substring(0, idx);
}

function basename(path) {
  var idx = path.lastIndexOf('/');
  return idx === -1 ? path : path.substring(idx + 1);
}

function joinPath(parent, name) {
  if (!parent) {
    return '/' + name;
  }
  if (parent.charAt(parent.length - 1) === '/') {
    return parent + name;
  }
  return parent + '/' + name;
}

function isVideoName(name) {
  var idx = name.lastIndexOf('.');
  if (idx < 1) {
    return false;
  }
  return !!VIDEO_EXT[name.substring(idx + 1).toLowerCase()];
}

function byName(a, b) {
  return a.name.localeCompare(b.name);
}

function displayName(filename) {
  return String(filename).replace(/\.[^.]+$/, '').replace(/[._]+/g, ' ');
}

module.exports = {
  QnapClient: QnapClient,
  dirname: dirname,
  basename: basename,
  displayName: displayName,
  isVideoName: isVideoName
};
