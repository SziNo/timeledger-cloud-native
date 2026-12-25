// CloudFront Function, viewer request: the Angular app's routes (/week, /admin/members) are not files in the bucket.
// A path whose last part has no dot gets the app's index.html; the browser keeps its URL and the Angular router
// shows the page. Paths with a dot (/main-3F2C1AB.js, /favicon.ico) are files: left as they are.
// Runtime cloudfront-js-2.0: plain JavaScript, no imports, a few milliseconds at most.
function handler(event) {
  var request = event.request;
  var lastPart = request.uri.split("/").pop();

  if (lastPart.indexOf(".") === -1) {
    request.uri = "/index.html";
  }

  return request;
}
